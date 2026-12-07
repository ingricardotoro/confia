package com.confia.charges.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.catalog.infrastructure.JooqPaymentConceptDirectory;
import com.confia.charges.ChargesLedgerFixture;
import com.confia.charges.FixedChargePayments;
import com.confia.charges.domain.AdjustmentAlreadyDecidedException;
import com.confia.charges.domain.AdjustmentExceedsBalanceException;
import com.confia.charges.domain.ApprovalExpiredException;
import com.confia.charges.domain.ChargeHasAdjustmentsException;
import com.confia.charges.domain.ChargeNotAdjustableException;
import com.confia.charges.domain.IdempotencyKeyRequiredException;
import com.confia.charges.domain.InvalidChargesValueException;
import com.confia.charges.domain.PostingAccountsIncompleteException;
import com.confia.charges.domain.ResourceNotFoundException;
import com.confia.charges.domain.SelfApprovalForbiddenException;
import com.confia.charges.infrastructure.JooqChargeRepository;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.shared.infrastructure.JooqAuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.students.infrastructure.JooqStudentDirectory;
import java.math.BigDecimal;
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
 * The adjustment in favor of the student with four-eyes approval (docs/cortes/charges-adjustments.md) on the real database with the real
 * triggers and the real ledger: the request that touches no account, the approval by ANOTHER person that posts the {@code ADJUSTMENT}
 * and makes the outstanding balance of the charge fall, and every edge case of the cut. The charge is the accrual of February: a
 * fictional base of 1,363.64 and a fictional 10 % tax make a total of exactly 1,500.00.
 */
class AdjustmentIT extends ChargesLedgerFixture {

    private static final String WHY = "Cobro de mas por error de captura";
    private static final String NO = "El cobro era correcto segun el contrato";

    private static AuthenticatedActor staff(Env env, UUID account) {
        return new AuthenticatedActor(account, env.institution(), UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), CLOCK.instant(), CLOCK.instant().plusSeconds(900));
    }

    private Env seedWithCharge() throws SQLException {
        Env env = seed(1, "1363.64", "10", "HNL");
        addAdjustmentsAccount(env, "INCOME");
        accrueFebruary(env, "accrual-1");
        return env;
    }

    private UUID chargeOf(Env env) throws SQLException {
        return chargesByStudent(env).get(env.students().get(0));
    }

    private AdjustmentView request(Env env, UUID charge, String amount, String key) {
        return requestAdjustment(CLOCK).request(env.actor(), UUID.randomUUID().toString(), key,
                new RequestAdjustment.Command(charge, amount, "HNL", WHY));
    }

    private AdjustmentView approve(AuthenticatedActor approver, UUID request, String key) {
        return decideAdjustment(CLOCK).approve(approver, UUID.randomUUID().toString(), key, request);
    }

    private static long audits(Env env, String action) throws SQLException {
        return scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? and action = ?",
                env.institution(), action);
    }

    private static long adjustmentTransactions(Env env) throws SQLException {
        return scalar(env.institution(),
                "select count(*) from ledger_transaction where institution_id = ? and kind = 'ADJUSTMENT'", env.institution());
    }

    private static String sha256(String text) {
        return java.util.HexFormat.of().formatHex(com.confia.shared.security.Digests
                .sha256(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private List<StudentChargeView> chargesOf(Env env) {
        return listStudentCharges().list(env.actor(), UUID.randomUUID().toString(), env.students().get(0),
                new ChargeFilter(null, null, null, false), new PageRequest(0, 50, "periodStart", true)).items();
    }

    private BigDecimal outstandingOf(Env env, UUID charge) {
        return chargesOf(env).stream().filter(view -> view.charge().id().equals(charge)).findFirst().orElseThrow()
                .outstanding().amount();
    }

    // --- The acceptance criterion ---

    @Test
    void aHundredOnAChargeOfFifteenHundredLeavesFourteenHundredTheLedgerBalancedAndBothActorsInTheTrail() throws SQLException {
        Env env = seedWithCharge();
        UUID student = env.students().get(0);
        UUID charge = chargeOf(env);
        UUID approverAccount = UUID.randomUUID();

        AdjustmentView pending = request(env, charge, "100.00", "request-1");

        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(pending.amount().toPlainString()).isEqualTo("100.0000");
        assertThat(pending.conceptCode()).isEqualTo("COL");
        assertThat(pending.studentCode()).startsWith("E-");
        assertThat(pending.periodLabel()).isEqualTo("2027-02");
        assertThat(pending.expiresAt()).isEqualTo(CLOCK.instant().plus(Duration.ofHours(72)));
        // A pending request changes nothing: the balance of the student and the outstanding of the charge are the same.
        assertThat(balanceOf(env, student)).isEqualByComparingTo("1500.00");
        assertThat(adjustmentTransactions(env)).isZero();
        assertThat(outstandingOf(env, charge)).isEqualByComparingTo("1500.00");

        AdjustmentView approved = approve(staff(env, approverAccount), pending.id(), "approve-1");

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decision().decidedBy()).isEqualTo(approverAccount);
        assertThat(approved.decision().ledgerTransactionId()).isNotNull();
        assertThat(balanceOf(env, student)).isEqualByComparingTo("1400.00");
        assertThat(outstandingOf(env, charge)).isEqualByComparingTo("1400.00");
        // The charge itself is untouched (INV-47).
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ? and id = ? "
                + "and total_amount = 1500 and base_amount = 1363.64 and tax_amount = 136.36", env.institution(), charge))
                .isEqualTo(1);
        // The ledger balances over the institution and the adjustment has its two entries and its reason.
        assertThat(decimal(env.institution(), "select coalesce(sum(case when side = 'DEBIT' then amount else -amount end), 0) "
                + "from ledger_entry where institution_id = ?", env.institution())).isEqualByComparingTo("0.00");
        assertThat(scalar(env.institution(), "select count(*) from ledger_entry e join ledger_transaction t on "
                + "t.institution_id = e.institution_id and t.id = e.transaction_id where t.institution_id = ? "
                + "and t.kind = 'ADJUSTMENT' and t.source_module = 'charges' and t.source_ref_id = ? and t.reason = ? "
                + "and e.amount = 100 and t.created_by = ?", env.institution(), pending.id(), WHY, approverAccount))
                .isEqualTo(2);
        // Both actors are in the trail and no text of a reason is.
        assertThat(audits(env, "charges.adjustment.requested")).isEqualTo(1);
        assertThat(audits(env, "charges.adjustment.approved")).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'charges.adjustment.requested' and actor_id = ? and reason = ?", env.institution(),
                env.admin(), sha256(WHY))).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'charges.adjustment.approved' and actor_id = ? and approver_id = ? and reason = ?",
                env.institution(), approverAccount, approverAccount, sha256(WHY))).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and (before_value::text like ? or after_value::text like ?)", env.institution(), "%captura%", "%captura%"))
                .isZero();
    }

    @Test
    void theStatementShowsTheAdjustmentLineWithItsReasonAndTheClosingBalanceFallsByItsAmount() throws SQLException {
        Env env = seedWithCharge();
        approve(staff(env, UUID.randomUUID()), request(env, chargeOf(env), "100.00", "request-1").id(), "approve-1");

        StatementView statement = new ViewStudentStatement(transactionRunner(), new JooqStudentDirectory(dsl), ledger(),
                new JooqChargeRepository(dsl), new JooqPaymentConceptDirectory(dsl), new JooqAuditLogWriter(dsl), CLOCK)
                .view(env.actor(), UUID.randomUUID().toString(), env.students().get(0), CurrencyCode.HNL,
                        LocalDate.parse("2027-02-01"), LocalDate.parse("2027-03-31"), 0, 50);

        List<StatementView.Line> lines = statement.sections().get(0).lines();
        assertThat(lines).extracting(StatementView.Line::kind).containsExactly("CHARGE", "ADJUSTMENT");
        StatementView.Line adjustment = lines.get(1);
        assertThat(adjustment.credit().toPlainString()).isEqualTo("100.0000");
        assertThat(adjustment.reason()).isEqualTo(WHY);
        assertThat(adjustment.balance().toPlainString()).isEqualTo("1400.0000");
        assertThat(statement.sections().get(0).closingBalance().toPlainString()).isEqualTo("1400.0000");
    }

    @Test
    void theChargesOfTheStudentShowWhatWasAdjustedAndAFullyAdjustedChargeIsSettled() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        approve(staff(env, UUID.randomUUID()), request(env, charge, "100.00", "request-1").id(), "approve-1");

        StudentChargeView view = chargesOf(env).get(0);
        assertThat(view.adjusted().toPlainString()).isEqualTo("100.0000");
        assertThat(view.paid().isZero()).isTrue();
        assertThat(view.outstanding().toPlainString()).isEqualTo("1400.0000");

        approve(staff(env, UUID.randomUUID()), request(env, charge, "1400.00", "request-2").id(), "approve-2");
        StudentChargeView settled = chargesOf(env).get(0);
        assertThat(settled.outstanding().isZero()).isTrue();
        assertThat(settled.settled()).isTrue();
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("0.00");
    }

    // --- The request ---

    @Test
    void theSameKeyAndTheSameRequestAnswerTheSameRequestAndAnotherBodyOrActorIsAMismatch() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        AdjustmentView first = request(env, charge, "100.00", "request-1");

        AdjustmentView again = request(env, charge, "100.0", "request-1");

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_request where institution_id = ?",
                env.institution())).isEqualTo(1);
        assertThat(audits(env, "charges.adjustment.requested")).isEqualTo(1);
        assertThatThrownBy(() -> request(env, charge, "101.00", "request-1"))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> requestAdjustment(CLOCK).request(staff(env, UUID.randomUUID()), UUID.randomUUID().toString(),
                "request-1", new RequestAdjustment.Command(charge, "100.00", "HNL", WHY)))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
    }

    @Test
    void theRequestRefusesZeroNegativeBeyondTheMinorUnitAnotherCurrencyAShortReasonAndAMissingKey() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        RequestAdjustment requests = requestAdjustment(CLOCK);
        String id = UUID.randomUUID().toString();

        for (String amount : List.of("0.00", "0", "-5.00", "10.005", "abc", "1e3")) {
            assertThatThrownBy(() -> requests.request(env.actor(), id, "k-" + amount,
                    new RequestAdjustment.Command(charge, amount, "HNL", WHY))).as(amount)
                    .isInstanceOf(InvalidChargesValueException.class);
        }
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-usd",
                new RequestAdjustment.Command(charge, "10.00", "USD", WHY))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, "k-short",
                new RequestAdjustment.Command(charge, "10.00", "HNL", "corto"))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> requests.request(env.actor(), id, null,
                new RequestAdjustment.Command(charge, "10.00", "HNL", WHY))).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_request where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void theRequestAcceptsTheWholeOutstandingBalanceAndTheSmallestUnitAndRefusesOneCentMore() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);

        assertThat(request(env, charge, "0.01", "k-small").status()).isEqualTo("PENDING");
        assertThat(request(env, charge, "1500.00", "k-all").status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> request(env, charge, "1500.01", "k-over")).isInstanceOf(AdjustmentExceedsBalanceException.class);
    }

    @Test
    void aChargeThatIsVoidedPaidInFullOrOfAnotherInstitutionOrUnknownIsNotAdjusted() throws SQLException {
        Env env = seedWithCharge();
        Env other = seedWithCharge();
        UUID charge = chargeOf(env);
        FixedChargePayments payments = new FixedChargePayments();

        assertThatThrownBy(() -> request(other, charge, "10.00", "k-other")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> request(env, UUID.randomUUID(), "10.00", "k-unknown"))
                .isInstanceOf(ResourceNotFoundException.class);
        payments.allocate(charge, Money.of("1500.00", CurrencyCode.HNL));
        assertThatThrownBy(() -> requestAdjustment(CLOCK, payments).request(env.actor(), UUID.randomUUID().toString(), "k-paid",
                new RequestAdjustment.Command(charge, "0.01", "HNL", WHY))).isInstanceOf(AdjustmentExceedsBalanceException.class);

        voidCharge().voidCharge(env.actor(), UUID.randomUUID().toString(), "void-1", charge, REASON);
        assertThatThrownBy(() -> request(env, charge, "10.00", "k-void")).isInstanceOf(ChargeNotAdjustableException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_request where institution_id = ?",
                env.institution())).isZero();
    }

    // --- The decision ---

    @Test
    void whoRequestedCannotApproveNorRejectAndNothingIsWritten() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");

        assertThatThrownBy(() -> approve(env.actor(), pending.id(), "approve-1"))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> decideAdjustment(CLOCK).reject(env.actor(), UUID.randomUUID().toString(), "reject-1",
                pending.id(), NO)).isInstanceOf(SelfApprovalForbiddenException.class);

        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_decision where institution_id = ?",
                env.institution())).isZero();
        assertThat(adjustmentTransactions(env)).isZero();
        assertThat(viewAdjustments(CLOCK).get(env.actor(), UUID.randomUUID().toString(), pending.id()).status())
                .isEqualTo("PENDING");
    }

    @Test
    void aRejectionNeedsItsReasonPostsNothingAndKeepsTheTextOutOfTheTrail() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");
        AuthenticatedActor approver = staff(env, UUID.randomUUID());

        assertThatThrownBy(() -> decideAdjustment(CLOCK).reject(approver, UUID.randomUUID().toString(), "reject-0",
                pending.id(), "corto")).isInstanceOf(InvalidChargesValueException.class);
        AdjustmentView rejected = decideAdjustment(CLOCK).reject(approver, UUID.randomUUID().toString(), "reject-1",
                pending.id(), NO);

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decision().reason()).isEqualTo(NO);
        assertThat(rejected.decision().ledgerTransactionId()).isNull();
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("1500.00");
        assertThat(adjustmentTransactions(env)).isZero();
        assertThat(audits(env, "charges.adjustment.rejected")).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'charges.adjustment.rejected' and reason = ? and approver_id = ?", env.institution(), sha256(NO),
                approver.accountId())).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and (before_value::text like ? or after_value::text like ?)", env.institution(), "%contrato%", "%contrato%"))
                .isZero();
    }

    @Test
    void aRequestIsDecidedOnceTheSameKeyReplaysTheDecisionAndAnotherKeyIsAConflict() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");
        AuthenticatedActor approver = staff(env, UUID.randomUUID());
        AdjustmentView first = approve(approver, pending.id(), "approve-1");

        AdjustmentView replay = approve(approver, pending.id(), "approve-1");

        assertThat(replay.decision().ledgerTransactionId()).isEqualTo(first.decision().ledgerTransactionId());
        assertThat(adjustmentTransactions(env)).isEqualTo(1);
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("1400.00");
        assertThatThrownBy(() -> approve(approver, pending.id(), "approve-2"))
                .isInstanceOf(AdjustmentAlreadyDecidedException.class);
        assertThatThrownBy(() -> decideAdjustment(CLOCK).reject(approver, UUID.randomUUID().toString(), "approve-1",
                pending.id(), NO)).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(audits(env, "charges.adjustment.approved")).isEqualTo(1);
    }

    @Test
    void aRequestOfAnotherInstitutionOrThatDoesNotExistIsNotFound() throws SQLException {
        Env env = seedWithCharge();
        Env other = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");

        assertThatThrownBy(() -> approve(staff(other, UUID.randomUUID()), pending.id(), "approve-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> approve(staff(env, UUID.randomUUID()), UUID.randomUUID(), "approve-2"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewAdjustments(CLOCK).get(staff(other, UUID.randomUUID()), UUID.randomUUID().toString(),
                pending.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(adjustmentTransactions(env)).isZero();
    }

    @Test
    void aRequestOfSeventyTwoHoursAndOneMinuteExpiresAndNothingIsWrittenButSeventyTwoSharpStillApproves() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        AdjustmentView late = request(env, charge, "100.00", "request-1");
        AdjustmentView sharp = request(env, charge, "200.00", "request-2");
        Clock limit = Clock.fixed(CLOCK.instant().plus(Duration.ofHours(72)), ZoneOffset.UTC);
        Clock beyond = Clock.fixed(CLOCK.instant().plus(Duration.ofHours(72)).plus(Duration.ofMinutes(1)), ZoneOffset.UTC);
        AuthenticatedActor approver = staff(env, UUID.randomUUID());

        assertThat(viewAdjustments(beyond).get(approver, UUID.randomUUID().toString(), late.id()).status()).isEqualTo("EXPIRED");
        assertThatThrownBy(() -> decideAdjustment(beyond).approve(approver, UUID.randomUUID().toString(), "approve-1",
                late.id())).isInstanceOf(ApprovalExpiredException.class);
        assertThatThrownBy(() -> decideAdjustment(beyond).reject(approver, UUID.randomUUID().toString(), "reject-1",
                late.id(), NO)).isInstanceOf(ApprovalExpiredException.class);
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_decision where institution_id = ?",
                env.institution())).isZero();
        assertThat(adjustmentTransactions(env)).isZero();

        assertThat(viewAdjustments(limit).get(approver, UUID.randomUUID().toString(), sharp.id()).status()).isEqualTo("PENDING");
        assertThat(decideAdjustment(limit).approve(approver, UUID.randomUUID().toString(), "approve-2", sharp.id()).status())
                .isEqualTo("APPROVED");
    }

    // --- What changed between the request and the approval ---

    @Test
    void twoPendingAdjustmentsThatTogetherExceedTheBalanceApproveTheFirstAndRefuseTheSecond() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        AdjustmentView first = request(env, charge, "900.00", "request-1");
        AdjustmentView second = request(env, charge, "900.00", "request-2");
        AuthenticatedActor approver = staff(env, UUID.randomUUID());

        approve(approver, first.id(), "approve-1");

        assertThatThrownBy(() -> approve(approver, second.id(), "approve-2")).isInstanceOf(AdjustmentExceedsBalanceException.class);
        assertThat(adjustmentTransactions(env)).isEqualTo(1);
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("600.00");
        assertThat(viewAdjustments(CLOCK).get(approver, UUID.randomUUID().toString(), second.id()).status()).isEqualTo("PENDING");
    }

    @Test
    void aPaymentAppliedBetweenTheRequestAndTheApprovalMakesTheApprovalExceedTheBalance() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        FixedChargePayments payments = new FixedChargePayments();
        AdjustmentView pending = requestAdjustment(CLOCK, payments).request(env.actor(), UUID.randomUUID().toString(),
                "request-1", new RequestAdjustment.Command(charge, "600.00", "HNL", WHY));
        payments.allocate(charge, Money.of("1000.00", CurrencyCode.HNL));

        assertThatThrownBy(() -> decideAdjustment(CLOCK, payments).approve(staff(env, UUID.randomUUID()),
                UUID.randomUUID().toString(), "approve-1", pending.id())).isInstanceOf(AdjustmentExceedsBalanceException.class);

        assertThat(adjustmentTransactions(env)).isZero();
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_decision where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void aChargeVoidedBetweenTheRequestAndTheApprovalIsNotAdjustedAndAnAdjustedChargeIsNotVoided() throws SQLException {
        Env env = seed(2, "1363.64", "10", "HNL");
        addAdjustmentsAccount(env, "INCOME");
        accrueFebruary(env, "accrual-1");
        var charges = chargesByStudent(env);
        UUID toVoid = charges.get(env.students().get(0));
        UUID adjusted = charges.get(env.students().get(1));
        AdjustmentView pendingOnVoided = request(env, toVoid, "100.00", "request-1");
        approve(staff(env, UUID.randomUUID()), request(env, adjusted, "100.00", "request-2").id(), "approve-2");

        voidCharge().voidCharge(env.actor(), UUID.randomUUID().toString(), "void-1", toVoid, REASON);
        assertThatThrownBy(() -> approve(staff(env, UUID.randomUUID()), pendingOnVoided.id(), "approve-1"))
                .isInstanceOf(ChargeNotAdjustableException.class);
        assertThatThrownBy(() -> voidCharge().voidCharge(env.actor(), UUID.randomUUID().toString(), "void-2", adjusted, REASON))
                .isInstanceOf(ChargeHasAdjustmentsException.class);

        assertThat(adjustmentTransactions(env)).isEqualTo(1);
        assertThat(scalar(env.institution(), "select count(*) from charges_charge_void where institution_id = ?",
                env.institution())).isEqualTo(1);
    }

    @Test
    void aMapWithoutTheAdjustmentsAccountRefusesTheApprovalAndNothingIsWritten() throws SQLException {
        Env env = seed(1, "1363.64", "10", "HNL");
        accrueFebruary(env, "accrual-1");
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");

        assertThatThrownBy(() -> approve(staff(env, UUID.randomUUID()), pending.id(), "approve-1"))
                .isInstanceOf(PostingAccountsIncompleteException.class);

        assertThat(adjustmentTransactions(env)).isZero();
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_decision where institution_id = ?",
                env.institution())).isZero();
    }

    // --- Concurrency ---

    @Test
    void twoApprovalsAtTheSameTimePostOneAdjustmentAndTheSecondOneIsAConflict() throws Exception {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");

        List<Object> outcomes = race(List.of(() -> approve(staff(env, UUID.randomUUID()), pending.id(), "approve-1"),
                () -> approve(staff(env, UUID.randomUUID()), pending.id(), "approve-2")));

        assertThat(outcomes.stream().filter(AdjustmentView.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(AdjustmentAlreadyDecidedException.class::isInstance)).hasSize(1);
        assertThat(adjustmentTransactions(env)).isEqualTo(1);
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("1400.00");
    }

    @Test
    void twoDifferentAdjustmentsThatTogetherExceedTheBalanceNeverBothCommitUnderConcurrency() throws Exception {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        AdjustmentView first = request(env, charge, "900.00", "request-1");
        AdjustmentView second = request(env, charge, "900.00", "request-2");

        List<Object> outcomes = race(List.of(() -> approve(staff(env, UUID.randomUUID()), first.id(), "approve-1"),
                () -> approve(staff(env, UUID.randomUUID()), second.id(), "approve-2")));

        assertThat(outcomes.stream().filter(AdjustmentView.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(AdjustmentExceedsBalanceException.class::isInstance)).hasSize(1);
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("600.00");
    }

    @Test
    void theSameKeyAtTheSameTimeAnswersTheSameApproval() throws Exception {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env), "100.00", "request-1");
        AuthenticatedActor approver = staff(env, UUID.randomUUID());

        List<Object> outcomes = race(List.of(() -> approve(approver, pending.id(), "approve-1"),
                () -> approve(approver, pending.id(), "approve-1")));

        assertThat(outcomes).allMatch(AdjustmentView.class::isInstance);
        assertThat(adjustmentTransactions(env)).isEqualTo(1);
        assertThat(balanceOf(env, env.students().get(0))).isEqualByComparingTo("1400.00");
    }

    private static List<Object> race(List<Callable<AdjustmentView>> attempts) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(attempts.size());
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<AdjustmentView> attempt : attempts) {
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

    // --- The inbox and isolation ---

    @Test
    void theInboxFiltersByDerivedStatusAndStudentAndNeverReturnsAnotherInstitution() throws SQLException {
        Env env = seedWithCharge();
        Env other = seedWithCharge();
        UUID charge = chargeOf(env);
        AdjustmentView pending = request(env, charge, "100.00", "request-1");
        AdjustmentView approved = request(env, charge, "200.00", "request-2");
        approve(staff(env, UUID.randomUUID()), approved.id(), "approve-2");
        request(other, chargeOf(other), "50.00", "request-3");
        Clock later = Clock.fixed(CLOCK.instant().plus(Duration.ofHours(73)), ZoneOffset.UTC);
        PageRequest page = PageRequest.of(0, 50, null, AdjustmentFilter.SORT_FIELDS, "requestedAt", false);

        assertThat(viewAdjustments(CLOCK).list(env.actor(), UUID.randomUUID().toString(), AdjustmentFilter.none(), page)
                .items()).extracting(AdjustmentView::id).containsExactlyInAnyOrder(pending.id(), approved.id());
        assertThat(viewAdjustments(CLOCK).list(env.actor(), UUID.randomUUID().toString(), new AdjustmentFilter("PENDING", null),
                page).items()).extracting(AdjustmentView::id).containsExactly(pending.id());
        assertThat(viewAdjustments(CLOCK).list(env.actor(), UUID.randomUUID().toString(),
                new AdjustmentFilter("APPROVED", env.students().get(0)), page).items()).extracting(AdjustmentView::id)
                .containsExactly(approved.id());
        assertThat(viewAdjustments(later).list(env.actor(), UUID.randomUUID().toString(), new AdjustmentFilter("EXPIRED", null),
                page).items()).extracting(AdjustmentView::id).containsExactly(pending.id());
        assertThatThrownBy(() -> new AdjustmentFilter("NOPE", null)).isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void anotherInstitutionSeesNoRequestNorDecisionThroughRowLevelSecurity() throws SQLException {
        Env env = seedWithCharge();
        Env other = seed(0);
        approve(staff(env, UUID.randomUUID()), request(env, chargeOf(env), "100.00", "request-1").id(), "approve-1");

        assertThat(countVisibleAsApplication(env.institution(), "charges_adjustment_request")).isGreaterThanOrEqualTo(1);
        assertThat(countVisibleAsApplication(other.institution(), "charges_adjustment_request")).isZero();
        assertThat(countVisibleAsApplication(other.institution(), "charges_adjustment_decision")).isZero();
        assertThat(countWithSetting(null, "charges_adjustment_request")).isZero();
        assertThat(countWithSetting("", "charges_adjustment_decision")).isZero();
    }
}
