package com.confia.charges.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.charges.ChargesLedgerFixture;
import com.confia.charges.domain.ApprovalExpiredException;
import com.confia.charges.domain.IdempotencyKeyRequiredException;
import com.confia.charges.domain.InactiveReferenceException;
import com.confia.charges.domain.InvalidChargesValueException;
import com.confia.charges.domain.ManualChargeAlreadyDecidedException;
import com.confia.charges.domain.ManualChargeTaxUnavailableException;
import com.confia.charges.domain.ManualChargeTermsChangedException;
import com.confia.charges.domain.PostingAccountsIncompleteException;
import com.confia.charges.domain.ResourceNotFoundException;
import com.confia.charges.domain.SelfApprovalForbiddenException;
import com.confia.charges.domain.StudentNotEnrolledException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * The manual charge with four-eyes approval (docs/cortes/charges-manual-charges.md) on the real database with the real triggers and the
 * real ledger: the request that touches no account, the approval by ANOTHER person that creates the {@code MANUAL} charge, and every
 * edge case of the cut. The institution is seeded as the owner; its tax is a fictional 10 % and its prices, accounts and names are
 * fictional.
 */
class ManualChargeIT extends ChargesLedgerFixture {

    private static final LocalDate DUE = LocalDate.parse("2027-02-15");
    private static final String WHY = "Reposicion de carne de estudiante";

    private static AuthenticatedActor staff(Env env, UUID account) {
        return new AuthenticatedActor(account, env.institution(), UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), CLOCK.instant(), CLOCK.instant().plusSeconds(900));
    }

    private static RequestManualCharge.Command command(Env env, UUID student, String amount) {
        return new RequestManualCharge.Command(student, env.concept(), FEBRUARY, amount, "HNL", DUE, WHY);
    }

    private ManualChargeView request(Env env, UUID student, String amount, String key) {
        return requestManualCharge(CLOCK).request(env.actor(), UUID.randomUUID().toString(), key,
                command(env, student, amount));
    }

    private ManualChargeView approve(Env env, AuthenticatedActor approver, UUID request, String key) {
        return decideManualCharge(CLOCK).approve(approver, UUID.randomUUID().toString(), key, request);
    }

    private static long audits(Env env, String action) throws SQLException {
        return scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? and action = ?",
                env.institution(), action);
    }

    // --- The request touches no account ---

    @Test
    void aRequestComputesTheTaxAndTheTotalAndWritesNoChargeNoLedgerEntryAndOneAuditEntry() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);

        ManualChargeView pending = request(env, student, "500.00", "request-1");

        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(pending.base().toPlainString()).isEqualTo("500.0000");
        assertThat(pending.tax().toPlainString()).isEqualTo("50.0000");
        assertThat(pending.total().toPlainString()).isEqualTo("550.0000");
        assertThat(pending.taxRatePercent()).isEqualTo("10.0000");
        assertThat(pending.conceptCode()).isEqualTo("COL");
        assertThat(pending.studentCode()).startsWith("E-");
        assertThat(pending.periodLabel()).isEqualTo("2027-02");
        assertThat(pending.requestedBy()).isEqualTo(env.admin());
        assertThat(pending.expiresAt()).isEqualTo(CLOCK.instant().plus(Duration.ofHours(72)));
        assertThat(pending.decision()).isNull();
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
        assertThat(scalar(env.institution(), "select count(*) from ledger_transaction where institution_id = ?",
                env.institution())).isZero();
        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");
        assertThat(audits(env, "charges.manual_charge.requested")).isEqualTo(1);
    }

    @Test
    void theSameKeyAndTheSameRequestAnswerTheSameRequestAndAnotherBodyOrActorIsAMismatch() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        ManualChargeView first = request(env, student, "500.00", "request-1");

        ManualChargeView again = request(env, student, "500.0", "request-1");

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_request where institution_id = ?",
                env.institution())).isEqualTo(1);
        assertThat(audits(env, "charges.manual_charge.requested")).isEqualTo(1);
        assertThatThrownBy(() -> request(env, student, "501.00", "request-1"))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> requestManualCharge(CLOCK).request(staff(env, UUID.randomUUID()),
                UUID.randomUUID().toString(), "request-1", command(env, student, "500.00")))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
    }

    @Test
    void theRequestRefusesWhatBreaksItsRules() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        RequestManualCharge requests = requestManualCharge(CLOCK);
        String id = UUID.randomUUID().toString();
        List<String> badAmounts = List.of("0.00", "0", "-5.00", "10.005", "abc", "1e3", "100000000000.00");

        for (String amount : badAmounts) {
            assertThatThrownBy(() -> requests.request(env.actor(), id, "k-" + amount, command(env, student, amount)))
                    .as(amount).isInstanceOf(InvalidChargesValueException.class);
        }
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-eur", new RequestManualCharge.Command(student,
                env.concept(), FEBRUARY, "10.00", "EUR", DUE, WHY))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-day", new RequestManualCharge.Command(student,
                env.concept(), LocalDate.parse("2027-02-02"), "10.00", "HNL", DUE, WHY)))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-due-late", new RequestManualCharge.Command(student,
                env.concept(), FEBRUARY, "10.00", "HNL", LocalDate.parse("2027-03-29"), WHY)))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-due-early", new RequestManualCharge.Command(student,
                env.concept(), FEBRUARY, "10.00", "HNL", LocalDate.parse("2027-01-31"), WHY)))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-short", new RequestManualCharge.Command(student,
                env.concept(), FEBRUARY, "10.00", "HNL", DUE, "corto"))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-null", new RequestManualCharge.Command(student,
                env.concept(), FEBRUARY, "10.00", "HNL", DUE, null))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, null, command(env, student, "10.00")))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, " ", command(env, student, "10.00")))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "has space", command(env, student, "10.00")))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_request where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void theRequestAcceptsTheSmallestAndTheLargestWhatTheRulesAllow() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);

        ManualChargeView smallest = request(env, student, "0.01", "k-small");
        ManualChargeView largest = requestManualCharge(CLOCK).request(env.actor(), UUID.randomUUID().toString(), "k-large",
                new RequestManualCharge.Command(student, env.concept(), FEBRUARY, "1000000000.00", "HNL",
                        LocalDate.parse("2027-03-28"), WHY));

        // 0.01 * 10 % is a tenth of a cent: it rounds to zero tax, the base is the total.
        assertThat(smallest.tax().isZero()).isTrue();
        assertThat(smallest.total().toPlainString()).isEqualTo("0.0100");
        assertThat(largest.total().toPlainString()).isEqualTo("1100000000.0000");
        // The largest base the edge lets in overflows once the tax is added: a validation error, never an internal one.
        assertThatThrownBy(() -> requestManualCharge(CLOCK).request(env.actor(), UUID.randomUUID().toString(), "k-over",
                new RequestManualCharge.Command(student, env.concept(), FEBRUARY, "9999999999.99", "HNL", DUE, WHY)))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void theStudentAndTheConceptMustBelongToTheInstitutionBeActiveAndTheStudentBeEnrolled() throws SQLException {
        Env env = seed(1);
        Env other = seed(1);
        UUID student = env.students().get(0);
        UUID unenrolled = UUID.randomUUID();
        UUID inactiveStudent = UUID.randomUUID();
        UUID inactiveConcept = UUID.randomUUID();
        try (Connection c = StaffRoleFixtures.ownerTransaction(env.institution())) {
            exec(c, "insert into students_student (institution_id, id, student_code, first_name, last_name, birth_date, sex) "
                    + "values (?, ?, 'E-SIN', 'Ana', 'Prueba', date '2015-01-01', 'F')", env.institution(), unenrolled);
            exec(c, "insert into students_student (institution_id, id, student_code, first_name, last_name, birth_date, sex, "
                    + "status) values (?, ?, 'E-INA', 'Ana', 'Prueba', date '2015-01-01', 'F', 'INACTIVE')",
                    env.institution(), inactiveStudent);
            exec(c, "insert into catalog_payment_concept (institution_id, id, code, name, category, is_taxable, is_recurring, "
                    + "is_active) values (?, ?, 'OLD', 'Concepto viejo', 'FINE', false, false, false)", env.institution(),
                    inactiveConcept);
            c.commit();
        }
        RequestManualCharge requests = requestManualCharge(CLOCK);
        String id = UUID.randomUUID().toString();

        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-1", command(env, other.students().get(0), "10.00")))
                .as("a student of another institution").isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-2", command(env, UUID.randomUUID(), "10.00")))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-3", new RequestManualCharge.Command(student,
                other.concept(), FEBRUARY, "10.00", "HNL", DUE, WHY))).as("a concept of another institution")
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-4", new RequestManualCharge.Command(student,
                inactiveConcept, FEBRUARY, "10.00", "HNL", DUE, WHY))).isInstanceOf(InactiveReferenceException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-5", command(env, inactiveStudent, "10.00")))
                .isInstanceOf(InactiveReferenceException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-6", command(env, unenrolled, "10.00")))
                .as("a student without an enrollment").isInstanceOf(StudentNotEnrolledException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_request where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void aTaxableConceptWhoseRateCannotBeAppliedAndAnIncompleteMapRefuseTheRequest() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        try (Connection c = StaffRoleFixtures.ownerTransaction(env.institution())) {
            exec(c, "update catalog_tax_rate set is_active = false where institution_id = ?", env.institution());
            c.commit();
        }

        assertThatThrownBy(() -> request(env, student, "10.00", "k-1")).isInstanceOf(ManualChargeTaxUnavailableException.class);

        Env bare = seed(1);
        try (Connection c = StaffRoleFixtures.ownerTransaction(bare.institution())) {
            exec(c, "update catalog_payment_concept set is_taxable = false, tax_rate_id = null where institution_id = ?",
                    bare.institution());
            c.commit();
        }
        removeFromTheMap(bare, "REVENUE");
        assertThatThrownBy(() -> request(bare, bare.students().get(0), "10.00", "k-1"))
                .isInstanceOf(PostingAccountsIncompleteException.class);
    }

    // --- The approval ---

    @Test
    void anotherPersonApprovesAndTheMANUALChargeIsPostedWithItsEntriesItsDecisionAndTwoAuditActors() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        UUID approverAccount = UUID.randomUUID();
        ManualChargeView pending = request(env, student, "500.00", "request-1");

        ManualChargeView approved = approve(env, staff(env, approverAccount), pending.id(), "approve-1");

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decision().kind()).isEqualTo("APPROVED");
        assertThat(approved.decision().decidedBy()).isEqualTo(approverAccount);
        assertThat(approved.decision().chargeId()).isNotNull();
        assertThat(approved.decision().reason()).isNull();
        UUID charge = approved.decision().chargeId();
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ? and id = ? "
                + "and origin = 'MANUAL' and student_id = ? and base_amount = 500 and tax_amount = 50 and total_amount = 550 "
                + "and discount_amount = 0 and period_start = date '2027-02-01' and period_label = '2027-02' "
                + "and due_on = date '2027-02-15' and created_by = ? and enrollment_id is null and plan_id is null",
                env.institution(), charge, student, approverAccount)).isEqualTo(1);
        assertThat(balanceOf(env, student)).isEqualByComparingTo("550.00");
        // The ledger balances: debits equal credits over the whole institution, and the three entries of the charge are there.
        assertThat(decimal(env.institution(), "select coalesce(sum(case when side = 'DEBIT' then amount else -amount end), 0) "
                + "from ledger_entry where institution_id = ?", env.institution())).isEqualByComparingTo("0.00");
        assertThat(scalar(env.institution(), "select count(*) from ledger_entry e join charges_charge c on "
                + "c.institution_id = e.institution_id and c.ledger_transaction_id = e.transaction_id "
                + "where c.institution_id = ? and c.id = ?", env.institution(), charge)).isEqualTo(3);
        assertThat(scalar(env.institution(), "select count(*) from ledger_transaction t join charges_charge c on "
                + "c.institution_id = t.institution_id and c.ledger_transaction_id = t.id and t.effective_on = date '2027-02-01' "
                + "and t.kind = 'CHARGE' and t.source_module = 'charges' where c.institution_id = ? and c.id = ?",
                env.institution(), charge)).isEqualTo(1);
        // The trail holds the request and the approval with two different actors, and never the text of a reason.
        assertThat(audits(env, "charges.manual_charge.requested")).isEqualTo(1);
        assertThat(audits(env, "charges.manual_charge.approved")).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'charges.manual_charge.approved' and actor_id = ? and approver_id = ?", env.institution(),
                approverAccount, approverAccount)).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'charges.manual_charge.requested' and actor_id = ? and reason = ?", env.institution(),
                env.admin(), sha256(WHY)))
                .isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and (before_value::text like ? or after_value::text like ?)", env.institution(), "%carne%", "%carne%")).isZero();
    }

    private static String sha256(String text) {
        return java.util.HexFormat.of().formatHex(com.confia.shared.security.Digests
                .sha256(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void whoRequestedCannotApproveNorRejectAndNothingIsWritten() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0), "500.00", "request-1");

        assertThatThrownBy(() -> approve(env, env.actor(), pending.id(), "approve-1"))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> decideManualCharge(CLOCK).reject(env.actor(), UUID.randomUUID().toString(), "reject-1",
                pending.id(), "No corresponde cobrar este carne")).isInstanceOf(SelfApprovalForbiddenException.class);

        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
        assertThat(scalar(env.institution(), "select count(*) from ledger_transaction where institution_id = ?",
                env.institution())).isZero();
        assertThat(viewManualCharges(CLOCK).get(env.actor(), UUID.randomUUID().toString(), pending.id()).status())
                .isEqualTo("PENDING");
    }

    @Test
    void aRequestIsDecidedOnceTheSameKeyReplaysTheDecisionAndAnotherKeyIsAConflict() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        AuthenticatedActor approver = staff(env, UUID.randomUUID());
        ManualChargeView pending = request(env, student, "500.00", "request-1");
        ManualChargeView approved = approve(env, approver, pending.id(), "approve-1");

        ManualChargeView replay = approve(env, approver, pending.id(), "approve-1");

        assertThat(replay.decision().chargeId()).isEqualTo(approved.decision().chargeId());
        assertThat(replay.status()).isEqualTo("APPROVED");
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isEqualTo(1);
        assertThat(balanceOf(env, student)).isEqualByComparingTo("550.00");
        assertThatThrownBy(() -> approve(env, approver, pending.id(), "approve-2"))
                .isInstanceOf(ManualChargeAlreadyDecidedException.class);
        assertThatThrownBy(() -> approve(env, staff(env, UUID.randomUUID()), pending.id(), "approve-1"))
                .as("another actor with the key of the first").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> decideManualCharge(CLOCK).reject(approver, UUID.randomUUID().toString(), "reject-1",
                pending.id(), "No corresponde cobrar este carne")).isInstanceOf(ManualChargeAlreadyDecidedException.class);
        ManualChargeView other = request(env, student, "20.00", "request-2");
        assertThatThrownBy(() -> approve(env, approver, other.id(), "approve-1"))
                .as("the key of another request").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isEqualTo(1);
        assertThat(balanceOf(env, student)).isEqualByComparingTo("550.00");
    }

    @Test
    void aRejectionNeedsItsReasonPostsNothingAndKeepsTheTextOutOfTheTrail() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        AuthenticatedActor approver = staff(env, UUID.randomUUID());
        ManualChargeView pending = request(env, student, "500.00", "request-1");
        DecideManualCharge decide = decideManualCharge(CLOCK);
        String requestId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> decide.reject(approver, requestId, "reject-1", pending.id(), "corto"))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> decide.reject(approver, requestId, "reject-1", pending.id(), null))
                .isInstanceOf(InvalidChargesValueException.class);
        ManualChargeView rejected = decide.reject(approver, requestId, "reject-1", pending.id(),
                "El carne ya fue repuesto en secretaria");

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decision().reason()).isEqualTo("El carne ya fue repuesto en secretaria");
        assertThat(rejected.decision().chargeId()).isNull();
        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
        assertThat(audits(env, "charges.manual_charge.rejected")).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'charges.manual_charge.rejected' and reason = ? and after_value::text not like ?", env.institution(),
                sha256("El carne ya fue repuesto en secretaria"), "%repuesto%")).isEqualTo(1);
        assertThatThrownBy(() -> approve(env, approver, pending.id(), "approve-1"))
                .isInstanceOf(ManualChargeAlreadyDecidedException.class);
    }

    @Test
    void aRequestOfAnotherInstitutionOrThatDoesNotExistIsNotFound() throws SQLException {
        Env env = seed(1);
        Env other = seed(1);
        ManualChargeView pending = request(env, env.students().get(0), "500.00", "request-1");
        DecideManualCharge decide = decideManualCharge(CLOCK);

        assertThatThrownBy(() -> approve(other, staff(other, UUID.randomUUID()), pending.id(), "approve-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> decide.reject(staff(other, UUID.randomUUID()), UUID.randomUUID().toString(), "reject-1",
                pending.id(), "No corresponde cobrar este carne")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> approve(env, staff(env, UUID.randomUUID()), UUID.randomUUID(), "approve-2"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewManualCharges(CLOCK).get(other.actor(), UUID.randomUUID().toString(), pending.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(viewManualCharges(CLOCK).list(other.actor(), UUID.randomUUID().toString(), ManualChargeFilter.none(),
                new PageRequest(0, 50, "requestedAt", false)).total()).isZero();
        assertThatThrownBy(() -> approve(env, staff(env, UUID.randomUUID()), pending.id(), null))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
    }

    // --- The 72 hours ---

    @Test
    void aRequestOfSeventyTwoHoursAndOneMinuteExpiresAndNothingIsWrittenButSeventyTwoSharpStillApproves()
            throws SQLException {
        Env env = seed(2);
        ManualChargeView late = request(env, env.students().get(0), "500.00", "request-1");
        ManualChargeView sharp = request(env, env.students().get(1), "500.00", "request-2");
        Clock limit = Clock.fixed(CLOCK.instant().plus(Duration.ofHours(72)), ZoneOffset.UTC);
        Clock beyond = Clock.fixed(CLOCK.instant().plus(Duration.ofHours(72)).plus(Duration.ofMinutes(1)), ZoneOffset.UTC);
        AuthenticatedActor approver = staff(env, UUID.randomUUID());

        assertThat(viewManualCharges(beyond).get(approver, UUID.randomUUID().toString(), late.id()).status())
                .isEqualTo("EXPIRED");
        assertThatThrownBy(() -> decideManualCharge(beyond).approve(approver, UUID.randomUUID().toString(), "approve-1",
                late.id())).isInstanceOf(ApprovalExpiredException.class);
        assertThatThrownBy(() -> decideManualCharge(beyond).reject(approver, UUID.randomUUID().toString(), "reject-1",
                late.id(), "No corresponde cobrar este carne")).isInstanceOf(ApprovalExpiredException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();

        assertThat(viewManualCharges(limit).get(approver, UUID.randomUUID().toString(), sharp.id()).status())
                .isEqualTo("PENDING");
        assertThat(decideManualCharge(limit).approve(approver, UUID.randomUUID().toString(), "approve-2", sharp.id())
                .status()).isEqualTo("APPROVED");
    }

    // --- The terms ---

    @Test
    void aChangeOfTheTaxBetweenTheRequestAndTheApprovalRefusesTheApprovalAndPostsNothing() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        ManualChargeView pending = request(env, student, "500.00", "request-1");
        raiseTheTaxTo15(env);

        assertThatThrownBy(() -> approve(env, staff(env, UUID.randomUUID()), pending.id(), "approve-1"))
                .isInstanceOf(ManualChargeTermsChangedException.class);

        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");
    }

    /** A validity is never edited: the open one is closed the day before the month of the charge and a new one starts in it. */
    private static void raiseTheTaxTo15(Env env) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(env.institution())) {
            exec(c, "update catalog_tax_rate_period set valid_to = date '2027-01-31' where institution_id = ?",
                    env.institution());
            exec(c, "insert into catalog_tax_rate_period (institution_id, id, tax_rate_id, rate_percent, valid_from, created_by) "
                    + "select institution_id, ?, tax_rate_id, 15, date '2027-02-01', created_by from catalog_tax_rate_period "
                    + "where institution_id = ?", UUID.randomUUID(), env.institution());
            c.commit();
        }
    }

    @Test
    void aRateThatCannotBeAppliedAnymoreAndAChangeOfCategoryAreAChangeOfTermsAndAnInactiveConceptIsInactive()
            throws SQLException {
        Env inactiveRate = seed(1);
        ManualChargeView first = request(inactiveRate, inactiveRate.students().get(0), "500.00", "request-1");
        try (Connection c = StaffRoleFixtures.ownerTransaction(inactiveRate.institution())) {
            exec(c, "update catalog_tax_rate set is_active = false where institution_id = ?", inactiveRate.institution());
            c.commit();
        }
        assertThatThrownBy(() -> approve(inactiveRate, staff(inactiveRate, UUID.randomUUID()), first.id(), "approve-1"))
                .isInstanceOf(ManualChargeTermsChangedException.class);

        Env category = seed(1);
        ManualChargeView second = request(category, category.students().get(0), "500.00", "request-1");
        try (Connection c = StaffRoleFixtures.ownerTransaction(category.institution())) {
            exec(c, "update catalog_payment_concept set category = 'MATERIAL' where institution_id = ?",
                    category.institution());
            c.commit();
        }
        assertThatThrownBy(() -> approve(category, staff(category, UUID.randomUUID()), second.id(), "approve-1"))
                .isInstanceOf(ManualChargeTermsChangedException.class);

        Env inactiveConcept = seed(1);
        ManualChargeView third = request(inactiveConcept, inactiveConcept.students().get(0), "500.00", "request-1");
        try (Connection c = StaffRoleFixtures.ownerTransaction(inactiveConcept.institution())) {
            exec(c, "update catalog_payment_concept set is_active = false where institution_id = ?",
                    inactiveConcept.institution());
            c.commit();
        }
        assertThatThrownBy(() -> approve(inactiveConcept, staff(inactiveConcept, UUID.randomUUID()), third.id(), "approve-1"))
                .isInstanceOf(InactiveReferenceException.class);
        assertThat(scalar(inactiveConcept.institution(), "select count(*) from charges_charge where institution_id = ?",
                inactiveConcept.institution())).isZero();
    }

    @Test
    void aMapOfAccountsThatCannotPostTheChargeRefusesTheApprovalAndNothingIsWritten() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0), "500.00", "request-1");
        removeFromTheMap(env, "TAX_PAYABLE");

        assertThatThrownBy(() -> approve(env, staff(env, UUID.randomUUID()), pending.id(), "approve-1"))
                .isInstanceOf(PostingAccountsIncompleteException.class);

        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
    }

    /** The map is never emptied by the application (its guard refuses the delete): the test takes the guard off for one statement. */
    private static void removeFromTheMap(Env env, String purpose) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(env.institution())) {
            exec(c, "alter table charges_posting_account disable trigger user");
            exec(c, "delete from charges_posting_account where institution_id = ? and purpose = ?", env.institution(),
                    purpose);
            exec(c, "alter table charges_posting_account enable trigger user");
            c.commit();
        }
    }

    // --- Concurrency ---

    @Test
    void anApprovalAndARejectionAtTheSameTimeLeaveExactlyOneDecisionAndTheLoserWritesNothing() throws Exception {
        for (int round = 0; round < 3; round++) {
            Env env = seed(1);
            UUID student = env.students().get(0);
            ManualChargeView pending = request(env, student, "500.00", "request-1");
            List<Callable<ManualChargeView>> attempts = List.of(
                    () -> approve(env, staff(env, UUID.randomUUID()), pending.id(), "approve-1"),
                    () -> decideManualCharge(CLOCK).reject(staff(env, UUID.randomUUID()), UUID.randomUUID().toString(),
                            "reject-1", pending.id(), "No corresponde cobrar este carne"));

            List<Object> outcomes = race(attempts);

            assertThat(outcomes.stream().filter(ManualChargeView.class::isInstance)).hasSize(1);
            assertThat(outcomes.stream().filter(ManualChargeAlreadyDecidedException.class::isInstance)).hasSize(1);
            assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                    env.institution())).isEqualTo(1);
            long charges = scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                    env.institution());
            long approvals = scalar(env.institution(), "select count(*) from charges_manual_charge_decision "
                    + "where institution_id = ? and decision = 'APPROVED'", env.institution());
            assertThat(charges).as("a charge exists if and only if the approval won").isEqualTo(approvals);
            assertThat(balanceOf(env, student)).isEqualByComparingTo(approvals == 1 ? "550.00" : "0.00");
        }
    }

    @Test
    void twoApprovalsAtTheSameTimeCreateOneChargeAndTheSecondOneIsAConflict() throws Exception {
        Env env = seed(1);
        UUID student = env.students().get(0);
        ManualChargeView pending = request(env, student, "500.00", "request-1");
        List<Callable<ManualChargeView>> attempts = List.of(
                () -> approve(env, staff(env, UUID.randomUUID()), pending.id(), "approve-1"),
                () -> approve(env, staff(env, UUID.randomUUID()), pending.id(), "approve-2"));

        List<Object> outcomes = race(attempts);

        assertThat(outcomes.stream().filter(ManualChargeView.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(ManualChargeAlreadyDecidedException.class::isInstance)).hasSize(1);
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isEqualTo(1);
        assertThat(balanceOf(env, student)).isEqualByComparingTo("550.00");
    }

    @Test
    void theSameKeyAtTheSameTimeAnswersTheSameApproval() throws Exception {
        Env env = seed(1);
        UUID student = env.students().get(0);
        ManualChargeView pending = request(env, student, "500.00", "request-1");
        AuthenticatedActor approver = staff(env, UUID.randomUUID());
        List<Callable<ManualChargeView>> attempts = List.of(() -> approve(env, approver, pending.id(), "approve-1"),
                () -> approve(env, approver, pending.id(), "approve-1"));

        List<Object> outcomes = race(attempts);

        assertThat(outcomes).allMatch(ManualChargeView.class::isInstance);
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isEqualTo(1);
        assertThat(balanceOf(env, student)).isEqualByComparingTo("550.00");
    }

    private static List<Object> race(List<Callable<ManualChargeView>> attempts) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(attempts.size());
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<ManualChargeView> attempt : attempts) {
                futures.add(pool.submit(() -> {
                    go.await();
                    try {
                        return attempt.call();
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            go.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                try {
                    outcomes.add(future.get());
                } catch (ExecutionException e) {
                    throw new AssertionError("a thread failed", e);
                }
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    // --- After the approval ---

    @Test
    void anApprovedManualChargeIsListedWithItsOriginAndIsVoidedLikeAnyOther() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        AuthenticatedActor approver = staff(env, UUID.randomUUID());
        ManualChargeView approved = approve(env, approver, request(env, student, "500.00", "request-1").id(), "approve-1");

        Page<StudentChargeView> charges = listStudentCharges().list(env.actor(), UUID.randomUUID().toString(), student,
                ChargeFilter.none(), new PageRequest(0, 50, "periodStart", false));

        assertThat(charges.items()).hasSize(1);
        assertThat(charges.items().get(0).charge().origin()).isEqualTo("MANUAL");
        assertThat(charges.items().get(0).charge().id()).isEqualTo(approved.decision().chargeId());
        assertThat(charges.items().get(0).charge().total().toPlainString()).isEqualTo("550.0000");
        assertThat(charges.items().get(0).conceptCode()).isEqualTo("COL");

        voidCharge().voidCharge(approver, UUID.randomUUID().toString(), "void-1", approved.decision().chargeId(), REASON);

        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");
        assertThat(scalar(env.institution(), "select count(*) from charges_charge_void where institution_id = ?",
                env.institution())).isEqualTo(1);
    }

    @Test
    void theInboxFiltersByDerivedStatusAndStudentAndNeverReturnsAnotherInstitution() throws SQLException {
        Env env = seed(3);
        AuthenticatedActor approver = staff(env, UUID.randomUUID());
        UUID s1 = env.students().get(0);
        UUID s2 = env.students().get(1);
        UUID s3 = env.students().get(2);
        ManualChargeView toApprove = request(env, s1, "10.00", "r-1");
        ManualChargeView toReject = request(env, s2, "20.00", "r-2");
        ManualChargeView pending = request(env, s3, "30.00", "r-3");
        approve(env, approver, toApprove.id(), "a-1");
        decideManualCharge(CLOCK).reject(approver, UUID.randomUUID().toString(), "j-1", toReject.id(),
                "No corresponde cobrar este carne");
        Clock later = Clock.fixed(CLOCK.instant().plus(Duration.ofHours(73)), ZoneOffset.UTC);
        PageRequest page = new PageRequest(0, 50, "requestedAt", false);
        String rid = UUID.randomUUID().toString();

        assertThat(viewManualCharges(CLOCK).list(approver, rid, ManualChargeFilter.none(), page).total()).isEqualTo(3);
        assertThat(ids(viewManualCharges(CLOCK).list(approver, rid, new ManualChargeFilter("PENDING", null), page)))
                .containsExactly(pending.id());
        assertThat(ids(viewManualCharges(CLOCK).list(approver, rid, new ManualChargeFilter("APPROVED", null), page)))
                .containsExactly(toApprove.id());
        assertThat(ids(viewManualCharges(CLOCK).list(approver, rid, new ManualChargeFilter("REJECTED", null), page)))
                .containsExactly(toReject.id());
        assertThat(viewManualCharges(CLOCK).list(approver, rid, new ManualChargeFilter("EXPIRED", null), page).total())
                .isZero();
        assertThat(ids(viewManualCharges(later).list(approver, rid, new ManualChargeFilter("EXPIRED", null), page)))
                .containsExactly(pending.id());
        assertThat(viewManualCharges(later).list(approver, rid, new ManualChargeFilter("PENDING", null), page).total())
                .isZero();
        assertThat(ids(viewManualCharges(CLOCK).list(approver, rid, new ManualChargeFilter(null, s2), page)))
                .containsExactly(toReject.id());
        assertThat(viewManualCharges(CLOCK).list(approver, rid, ManualChargeFilter.none(),
                new PageRequest(0, 2, "total", true)).items()).extracting(ManualChargeView::id)
                .containsExactly(toApprove.id(), toReject.id());
        assertThat(viewManualCharges(CLOCK).list(approver, rid, ManualChargeFilter.none(),
                new PageRequest(1, 2, "dueOn", true)).items()).hasSize(1);
        assertThatThrownBy(() -> new ManualChargeFilter("PAID", null)).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> PageRequest.of(0, 50, "reason", ManualChargeFilter.SORT_FIELDS, "requestedAt", false))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    private static List<UUID> ids(Page<ManualChargeView> page) {
        return page.items().stream().map(ManualChargeView::id).toList();
    }

    @Test
    void anotherInstitutionSeesNoRequestNorDecisionThroughRowLevelSecurity() throws SQLException {
        Env env = seed(1);
        Env other = seed(0);
        approve(env, staff(env, UUID.randomUUID()), request(env, env.students().get(0), "500.00", "request-1").id(),
                "approve-1");

        assertThat(countVisibleAsApplication(env.institution(), "charges_manual_charge_request")).isGreaterThanOrEqualTo(1);
        assertThat(countVisibleAsApplication(other.institution(), "charges_manual_charge_request")).isZero();
        assertThat(countVisibleAsApplication(other.institution(), "charges_manual_charge_decision")).isZero();
        assertThat(countWithSetting(null, "charges_manual_charge_request")).isZero();
        assertThat(countWithSetting("", "charges_manual_charge_decision")).isZero();
    }
}
