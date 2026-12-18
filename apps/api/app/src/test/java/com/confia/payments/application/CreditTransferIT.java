package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.application.CreditViews.CreditApplicationView;
import com.confia.payments.application.ViewCreditSiblings.SiblingView;
import com.confia.payments.domain.ApprovalExpiredException;
import com.confia.payments.domain.CreditTransferAlreadyDecidedException;
import com.confia.payments.domain.CreditTransferredException;
import com.confia.payments.domain.IdempotencyKeyRequiredException;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.NotASiblingException;
import com.confia.payments.domain.NothingToApplyException;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.SelfApprovalForbiddenException;
import com.confia.payments.domain.TransferExceedsAvailableException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.support.StaffRoleFixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * The transfer of the credit balance of a student to a sibling against a real PostgreSQL (docs/cortes/payments-credit-transfer.md):
 * the siblings, the request that touches nothing, the approval by ANOTHER person that posts a balanced CREDIT_TRANSFER between the two
 * sub-accounts and pays the open charges of the sibling with the payments of the source, the rejection, the 72 hours, the permanent
 * keys, two approvals at the same time, an approval at the same time as a credit application, the isolation between institutions,
 * the reversal of a payment whose credit was transferred, and the rules the database repeats in triggers. The institution is seeded
 * with a fictional concept of 800.00 and a fictional 10 % tax, so each charge is 880.00 and a payment of 1,380.00 leaves the 500.00 of the acceptance criterion.
 * Accounts, prices and people are fictional.
 */
class CreditTransferIT extends PaymentsFixture {

    private static final String WHY = "El saldo a favor paga la mensualidad del hermano";
    private static final String NO = "No corresponde: el encargado pidio otra cosa";
    private static final String HASH = "a".repeat(64);

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    /** Two students that share a guardian, each with the charge of February (880.00): the first one paid 1,380.00 (500.00 credit). */
    private Pay siblings() throws SQLException {
        Pay pay = seedPayments(2, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        share(pay, pay.student(0), pay.student(1));
        cashPayment(pay, 0, "1380.00");
        return pay;
    }

    /** One guardian who is responsible for 100 percent of each of the students: they are siblings. */
    private void share(Pay pay, UUID... students) throws SQLException {
        UUID guardian = guardian(pay);
        for (UUID student : students) {
            link(pay, guardian, student, "100");
        }
    }

    private UUID guardian(Pay pay) throws SQLException {
        UUID guardian = UUID.randomUUID();
        ownerExec(pay, "insert into guardians_guardian (institution_id, id, guardian_code, first_name, last_name) "
                + "values (?, ?, ?, 'Tutora', 'De Prueba')", pay.institution(), guardian,
                "G-" + guardian.toString().substring(0, 8));
        return guardian;
    }

    private void link(Pay pay, UUID guardian, UUID student, String percent) throws SQLException {
        ownerExec(pay, "insert into guardians_guardian_student (institution_id, id, guardian_id, student_id, relationship, "
                + "financial_responsibility_percent, valid_from, created_by) values (?, ?, ?, ?, 'MOTHER', " + percent
                + ", date '2026-01-01', ?)", pay.institution(), UUID.randomUUID(), guardian, student,
                pay.administrator().accountId());
    }

    // The link closes on today's date in Honduras, the day the database checks against: current_date follows the session
    // time zone, which is a day ahead of Honduras from 6 p.m. to midnight there when the session runs in UTC.
    private void endLinks(Pay pay, UUID student) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, "update guardians_guardian_student set valid_to = (now() at time zone 'America/Tegucigalpa')::date "
                    + "where institution_id = ? "
                    + "and student_id = ?", pay.institution(), student);
            c.commit();
        }
    }

    private PaymentDetail cashPayment(Pay pay, int student, String amount) {
        return registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(student), amount));
    }

    private CreditTransferView request(Pay pay, String key, String amount) {
        return requestCreditTransfer().request(pay.accountant(), request(), key, pay.student(0), pay.student(1), amount, WHY);
    }

    private CreditTransferView approve(AuthenticatedActor approver, String key, UUID transfer) {
        return decideCreditTransfer().approve(approver, request(), key, transfer);
    }

    private BigDecimal available(Pay pay, int student) {
        return viewCredit().view(pay.cashier(), request(), pay.student(student)).credits().stream()
                .map(credit -> credit.available().amount()).findFirst().orElse(BigDecimal.ZERO);
    }

    private Money covered(Pay pay, UUID charge) throws SQLException {
        return Money.of(decimal(pay.institution(), "select coalesce(sum(a.amount), 0) from payments_payment_allocation a join "
                + "payments_payment p on p.institution_id = a.institution_id and p.id = a.payment_id where a.institution_id = ? "
                + "and a.charge_id = ? and p.status <> 'reversed'", pay.institution(), charge), CurrencyCode.HNL);
    }

    private UUID chargeOf(Pay pay, int student) throws SQLException {
        return firstId(pay.institution(), "select id from charges_charge where institution_id = ? and student_id = ? "
                + "order by period_start limit 1", pay.institution(), pay.student(student));
    }

    private long count(Pay pay, String sql, Object... parameters) throws SQLException {
        Object[] all = new Object[parameters.length + 1];
        all[0] = pay.institution();
        System.arraycopy(parameters, 0, all, 1, parameters.length);
        return scalar(pay.institution(), sql, all);
    }

    private long transfersPosted(Pay pay) throws SQLException {
        return count(pay, "select count(*) from ledger_transaction where institution_id = ? and kind = 'CREDIT_TRANSFER'");
    }

    private long ledgerTransactions(Pay pay) throws SQLException {
        return count(pay, "select count(*) from ledger_transaction where institution_id = ?");
    }

    private long allocations(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_payment_allocation where institution_id = ?");
    }

    private long decisions(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_credit_transfer_decision where institution_id = ?");
    }

    private long audits(Pay pay, String action) throws SQLException {
        return count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = ?", action);
    }

    private Clock at(Instant instant) {
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    // --- The acceptance criterion of the cut ---

    @Test
    void theAcceptanceExampleTransfers300OfThe500ToTheSiblingWhoOwes800() throws SQLException {
        Pay pay = siblings();
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("-500.00");
        UUID siblingCharge = chargeOf(pay, 1);
        long ledgerBefore = ledgerTransactions(pay);
        long allocationsBefore = allocations(pay);

        CreditTransferView requested = request(pay, "rq-1", "300.00");

        assertThat(requested.status()).isEqualTo("PENDING");
        assertThat(requested.amount()).isEqualTo(hnl("300.00"));
        assertThat(requested.fromStudentId()).isEqualTo(pay.student(0));
        assertThat(requested.toStudentId()).isEqualTo(pay.student(1));
        assertThat(requested.requestedBy()).isEqualTo(pay.accountant().accountId());
        assertThat(requested.fromStudentCode()).isNotBlank();
        assertThat(ledgerTransactions(pay)).as("a pending request touches no ledger").isEqualTo(ledgerBefore);
        assertThat(allocations(pay)).as("and no charge").isEqualTo(allocationsBefore);
        assertThat(covered(pay, siblingCharge).isZero()).isTrue();

        CreditTransferView approved = approve(pay.administrator(), "ap-1", requested.id());

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decision().decidedBy()).isEqualTo(pay.administrator().accountId());
        assertThat(approved.decision().ledgerTransactionId()).isNotNull();
        assertThat(approved.lines()).singleElement().satisfies(line -> {
            assertThat(line.paymentId()).isEqualTo(firstPayment(pay));
            assertThat(line.chargeId()).isEqualTo(siblingCharge);
            assertThat(line.amount()).isEqualTo(hnl("300.00"));
            assertThat(line.charge()).as("the charge is named for the reader").isNotNull();
        });
        assertThat(covered(pay, siblingCharge)).as("the charge of the sibling is covered by 300.00").isEqualTo(hnl("300.00"));
        assertThat(hnl("880.00").subtract(covered(pay, siblingCharge))).as("and keeps 580.00 pending").isEqualTo(hnl("580.00"));
        assertThat(available(pay, 0)).as("the source keeps 200.00 as credit").isEqualByComparingTo("200.00");
        assertThat(owed(pay, pay.student(0))).as("its balance moved by the 300.00 that left").isEqualByComparingTo("-200.00");
        assertThat(owed(pay, pay.student(1))).as("and the one of the sibling by the 300.00 that arrived").isEqualByComparingTo("580.00");
        assertThat(transfersPosted(pay)).isEqualTo(1);
        assertThat(ledgerTransactions(pay)).isEqualTo(ledgerBefore + 1);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).as("balanced").isEmpty();
        assertThat(count(pay, "select count(*) from ledger_entry e join ledger_transaction t on t.institution_id = "
                + "e.institution_id and t.id = e.transaction_id join ledger_student_account s on s.institution_id = "
                + "e.institution_id and s.id = e.student_account_id where e.institution_id = ? and t.kind = 'CREDIT_TRANSFER' "
                + "and e.amount = 300 and ((e.side = 'DEBIT' and s.student_id = ?) or (e.side = 'CREDIT' and s.student_id = ?))",
                pay.student(0), pay.student(1))).as("a debit of 300.00 to the source and a credit to the sibling").isEqualTo(2);
        assertThat(count(pay, "select count(*) from ledger_entry e join ledger_transaction t on t.institution_id = "
                + "e.institution_id and t.id = e.transaction_id where e.institution_id = ? and t.kind = 'CREDIT_TRANSFER'"))
                .as("and nothing else").isEqualTo(2);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'payments.credit.transferred' and entity_id = ? and approver_id = ? and after_value->>'amount' = '300.0000' "
                + "and after_value->>'fromStudentId' = ? and after_value->>'toStudentId' = ?", requested.id().toString(),
                pay.administrator().accountId(), pay.student(0).toString(), pay.student(1).toString()))
                .as("the approval is in the audit trail with the second person").isEqualTo(1);
        assertThat(audits(pay, "payments.credit.transfer_requested")).as("and so is the request").isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and (before_value::text like ? "
                + "or after_value::text like ?)", "%saldo a favor%", "%saldo a favor%"))
                .as("the typed reason never reaches the audit trail").isZero();
        Page<CreditTransferView> history = viewCreditTransfers().list(pay.accountant(), request(),
                new TransferFilter("APPROVED", pay.student(1)), new PageRequest(0, 50, "requestedAt", false));
        assertThat(history.total()).as("the sibling sees it too").isEqualTo(1);
        assertThat(history.items().get(0).lines()).hasSize(1);
    }

    private UUID firstPayment(Pay pay) throws SQLException {
        return firstId(pay.institution(), "select id from payments_payment where institution_id = ? and student_id = ? "
                + "order by registered_at limit 1", pay.institution(), pay.student(0));
    }

    @Test
    void theWholeCreditCanBeTransferredAndTheSiblingNeverGetsCredit() throws SQLException {
        Pay pay = siblings();

        CreditTransferView approved = approve(pay.administrator(), "ap-1", request(pay, "rq-1", "500.00").id());

        assertThat(approved.lines()).singleElement().satisfies(line -> assertThat(line.amount()).isEqualTo(hnl("500.00")));
        assertThat(available(pay, 0)).isEqualByComparingTo("0");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("0.00");
        assertThat(owed(pay, pay.student(1))).isEqualByComparingTo("380.00");
    }

    @Test
    void severalPaymentsGiveOldestFirstAndSeveralChargesReceiveInOrder() throws SQLException {
        Pay pay = siblings();
        // The second payment comes before the charge of March exists, so all of its 100.00 stays as credit with the 500.00 of the first.
        cashPayment(pay, 0, "100.00");
        accrue(pay.env(), "mar", MARCH);
        // The siblings owe 880.00 for February and 880.00 for March; the source has its own charge of March open, untouched here.
        CreditTransferView approved = approve(pay.administrator(), "ap-1",
                requestCreditTransfer().request(pay.accountant(), request(), "rq-1", pay.student(0), pay.student(1), "550.00", WHY)
                        .id());

        assertThat(approved.lines()).hasSize(2);
        assertThat(approved.lines().get(0).amount()).isEqualTo(hnl("500.00"));
        assertThat(approved.lines().get(1).amount()).isEqualTo(hnl("50.00"));
        assertThat(approved.lines().get(0).paymentId()).isNotEqualTo(approved.lines().get(1).paymentId());
        assertThat(approved.lines().get(0).chargeId()).as("February is due first").isEqualTo(chargeOf(pay, 1));
        assertThat(approved.lines().get(1).chargeId()).as("what is left of the first charge is paid first").isEqualTo(chargeOf(pay, 1));
        assertThat(available(pay, 0)).isEqualByComparingTo("50.00");
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    // --- Who may ask, who may decide, how long ---

    @Test
    void whoRequestedItNeverApprovesOrRejectsItAndNothingIsWritten() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        long ledgerBefore = ledgerTransactions(pay);

        assertThatThrownBy(() -> approve(pay.accountant(), "ap-self", requested.id()))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> decideCreditTransfer().reject(pay.accountant(), request(), "rj-self", requested.id(), NO))
                .isInstanceOf(SelfApprovalForbiddenException.class);

        assertThat(decisions(pay)).isZero();
        assertThat(ledgerTransactions(pay)).isEqualTo(ledgerBefore);
        assertThat(viewCreditTransfers().get(pay.accountant(), request(), requested.id()).status()).isEqualTo("PENDING");
    }

    @Test
    void aRejectionNeedsItsReasonLeavesNoEntryAndIsFinal() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        long ledgerBefore = ledgerTransactions(pay);
        long allocationsBefore = allocations(pay);

        assertThatThrownBy(() -> decideCreditTransfer().reject(pay.administrator(), request(), "rj-0", requested.id(), "corto"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        CreditTransferView rejected = decideCreditTransfer().reject(pay.administrator(), request(), "rj-1", requested.id(), NO);

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decision().reason()).isEqualTo(NO);
        assertThat(rejected.lines()).isEmpty();
        assertThat(ledgerTransactions(pay)).isEqualTo(ledgerBefore);
        assertThat(allocations(pay)).isEqualTo(allocationsBefore);
        assertThat(audits(pay, "payments.credit.transfer_rejected")).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and after_value::text like ?",
                "%" + NO + "%")).as("the typed reason never reaches the audit trail").isZero();
        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(CreditTransferAlreadyDecidedException.class);
        assertThatThrownBy(() -> decideCreditTransfer().reject(pay.administrator(), request(), "rj-2", requested.id(), NO))
                .isInstanceOf(CreditTransferAlreadyDecidedException.class);
        assertThat(transfersPosted(pay)).isZero();
    }

    @Test
    void aRequestExpiresAfter72HoursAndExactly72HoursIsStillInTime() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        Instant limit = requested.requestedAt().plus(Duration.ofHours(72));

        assertThatThrownBy(() -> decideCreditTransfer(at(limit.plusNanos(1_000))).approve(pay.administrator(), request(),
                "ap-late", requested.id())).isInstanceOf(ApprovalExpiredException.class);
        assertThatThrownBy(() -> decideCreditTransfer(at(limit.plusSeconds(1))).reject(pay.administrator(), request(), "rj-late",
                requested.id(), NO)).isInstanceOf(ApprovalExpiredException.class);
        assertThat(decisions(pay)).isZero();
        assertThat(transfersPosted(pay)).isZero();
        assertThat(new ViewCreditTransfers(transactionRunner(), new com.confia.payments.infrastructure.JooqCreditTransferRepository(dsl),
                new com.confia.students.infrastructure.JooqStudentDirectory(dsl), payable(), at(limit.plusSeconds(1)))
                .get(pay.accountant(), request(), requested.id()).status()).isEqualTo("EXPIRED");
        assertThat(viewCreditTransfers().list(pay.accountant(), request(), new TransferFilter("PENDING", null),
                new PageRequest(0, 50, "requestedAt", false)).total()).isEqualTo(1);

        CreditTransferView approved = decideCreditTransfer(at(limit)).approve(pay.administrator(), request(), "ap-limit",
                requested.id());
        assertThat(approved.status()).isEqualTo("APPROVED");
    }

    // --- Who is a sibling and what fits ---

    @Test
    void theSiblingsAreTheStudentsThatShareAGuardianWithACurrentLink() throws SQLException {
        Pay pay = seedPayments(4, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        UUID first = guardian(pay);
        UUID second = guardian(pay);
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            for (UUID guardian : List.of(first, second)) {
                exec(c, "insert into guardians_guardian_student (institution_id, id, guardian_id, student_id, relationship, "
                        + "financial_responsibility_percent, valid_from, created_by) values (?, ?, ?, ?, 'MOTHER', 50, "
                        + "date '2026-01-01', ?)", pay.institution(), UUID.randomUUID(), guardian, pay.student(0),
                        pay.administrator().accountId());
            }
            c.commit();
        }
        link(pay, first, pay.student(1), "100");
        link(pay, second, pay.student(2), "100");
        // The fourth student has a guardian of its own, which shares nothing with the first.
        share(pay, pay.student(3));

        List<SiblingView> found = viewCreditSiblings().view(pay.accountant(), request(), pay.student(0));

        assertThat(found).extracting(SiblingView::studentId).containsExactlyInAnyOrder(pay.student(1), pay.student(2));
        assertThat(found).allSatisfy(sibling -> assertThat(sibling.debts()).singleElement().satisfies(debt -> {
            assertThat(debt.currency()).isEqualTo(CurrencyCode.HNL);
            assertThat(debt.owed()).isEqualTo(hnl("880.00"));
        }));
        assertThat(viewCreditSiblings().view(pay.accountant(), request(), pay.student(3))).isEmpty();

        endLinks(pay, pay.student(2));
        assertThat(viewCreditSiblings().view(pay.accountant(), request(), pay.student(0))).extracting(SiblingView::studentId)
                .as("a link that ended makes no sibling").containsExactly(pay.student(1));
    }

    @Test
    void aStudentThatSharesNoGuardianTheSameStudentOrAnotherInstitutionIsRefused() throws SQLException {
        Pay pay = seedPayments(3, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        share(pay, pay.student(0), pay.student(1));
        Pay other = seedPayments(1, "800.00", "10");

        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "rq-1", pay.student(0), pay.student(2),
                "1.00", WHY)).as("no shared guardian").isInstanceOf(NotASiblingException.class);
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "rq-2", pay.student(0), pay.student(0),
                "1.00", WHY)).as("the same student").isInstanceOf(NotASiblingException.class);
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "rq-3", pay.student(0), other.student(0),
                "1.00", WHY)).as("another institution looks like a student that does not exist")
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "rq-4", other.student(0), pay.student(1),
                "1.00", WHY)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewCreditSiblings().view(pay.accountant(), request(), other.student(0)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(count(pay, "select count(*) from payments_credit_transfer_request where institution_id = ?")).isZero();
    }

    @Test
    void moreThanTheCreditOrThanTheSiblingOwesIsRefusedAtTheRequestAndNothingIsWritten() throws SQLException {
        Pay pay = siblings();

        assertThatThrownBy(() -> request(pay, "rq-1", "500.01")).as("more than the credit of the source")
                .isInstanceOf(TransferExceedsAvailableException.class);
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "rq-2", pay.student(1), pay.student(0),
                "1.00", WHY)).as("the sibling has no credit to give").isInstanceOf(TransferExceedsAvailableException.class);
        // The sibling pays what it owes: there is nothing left to receive.
        cashPayment(pay, 1, "880.00");
        assertThatThrownBy(() -> request(pay, "rq-3", "1.00")).as("a sibling that owes nothing")
                .isInstanceOf(TransferExceedsAvailableException.class);
        assertThat(count(pay, "select count(*) from payments_credit_transfer_request where institution_id = ?")).isZero();
        assertThat(audits(pay, "payments.credit.transfer_requested")).isZero();
    }

    @Test
    void theAmountIsPositiveInHnlWithAtMostTwoDecimals() throws SQLException {
        Pay pay = siblings();

        for (String amount : List.of("0", "0.00", "-1.00", "1.005", "abc", "")) {
            assertThatThrownBy(() -> request(pay, "rq-" + amount, amount)).as(amount)
                    .isInstanceOf(InvalidPaymentsValueException.class);
        }
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "rq-s", pay.student(0), pay.student(1),
                "1.00", "corto")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), null, pay.student(0), pay.student(1),
                "1.00", WHY)).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThat(request(pay, "rq-ok", "0.01").amount()).isEqualTo(hnl("0.01"));
    }

    // --- Everything is checked again under the locks ---

    @Test
    void aLinkThatEndedBetweenTheRequestAndTheApprovalRefusesTheApproval() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        endLinks(pay, pay.student(1));

        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id())).isInstanceOf(NotASiblingException.class);

        assertThat(transfersPosted(pay)).isZero();
        assertThat(decisions(pay)).isZero();
        assertThat(covered(pay, chargeOf(pay, 1)).isZero()).isTrue();
    }

    @Test
    void theCreditUsedBetweenTheRequestAndTheApprovalRefusesTheApproval() throws SQLException {
        Pay pay = siblings();
        accrue(pay.env(), "mar", MARCH);
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        CreditApplicationView applied = applyCredit().apply(pay.cashier(), request(), "ap-credit", pay.student(0), "HNL");
        assertThat(applied.amount()).as("the source applied its 500.00 to its own March charge").isEqualTo(hnl("500.00"));

        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(TransferExceedsAvailableException.class);

        assertThat(transfersPosted(pay)).isZero();
        assertThat(decisions(pay)).isZero();
    }

    @Test
    void theDebtPaidBetweenTheRequestAndTheApprovalRefusesTheApproval() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        cashPayment(pay, 1, "700.00");

        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(TransferExceedsAvailableException.class);

        assertThat(transfersPosted(pay)).isZero();
        CreditTransferView partial = request(pay, "rq-2", "100.00");
        assertThat(approve(pay.administrator(), "ap-2", partial.id()).status()).isEqualTo("APPROVED");
        assertThat(covered(pay, chargeOf(pay, 1))).as("700.00 paid by the sibling and 100.00 by the transfer")
                .isEqualTo(hnl("800.00"));
    }

    @Test
    void aVoidedChargeOfTheSiblingBetweenTheRequestAndTheApprovalIsSeenNow() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        voidCharge().voidCharge(pay.administrator(), request(), "void-1", chargeOf(pay, 1), REASON);

        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(TransferExceedsAvailableException.class);
        assertThat(transfersPosted(pay)).isZero();
    }

    // --- The permanent key ---

    @Test
    void theSameKeyWithTheSameBodyAnswersTheSameRequestAndAnotherBodyIsRefused() throws SQLException {
        Pay pay = siblings();

        CreditTransferView first = request(pay, "rq-same", "300.00");
        CreditTransferView again = request(pay, "rq-same", "300.00");

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(again.requestedAt()).isEqualTo(first.requestedAt());
        assertThat(count(pay, "select count(*) from payments_credit_transfer_request where institution_id = ?")).isEqualTo(1);
        assertThatThrownBy(() -> request(pay, "rq-same", "301.00")).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.administrator(), request(), "rq-same", pay.student(0),
                pay.student(1), "300.00", WHY)).as("another account with the same key and body")
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(audits(pay, "payments.credit.transfer_requested")).isEqualTo(1);
    }

    @Test
    void theSameApprovalKeyAnswersTheSameApprovalOnceAndAnotherRequestIsRefused() throws SQLException {
        Pay pay = siblings();
        CreditTransferView first = request(pay, "rq-1", "100.00");
        CreditTransferView second = request(pay, "rq-2", "200.00");

        CreditTransferView approved = approve(pay.administrator(), "ap-same", first.id());
        CreditTransferView replay = approve(pay.administrator(), "ap-same", first.id());

        assertThat(replay.status()).isEqualTo("APPROVED");
        assertThat(replay.decision().decidedAt()).isEqualTo(approved.decision().decidedAt());
        assertThat(replay.decision().ledgerTransactionId()).isEqualTo(approved.decision().ledgerTransactionId());
        assertThat(replay.lines()).isEqualTo(approved.lines());
        assertThat(transfersPosted(pay)).as("one posting").isEqualTo(1);
        assertThat(audits(pay, "payments.credit.transferred")).isEqualTo(1);
        assertThatThrownBy(() -> approve(pay.administrator(), "ap-same", second.id()))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> approve(pay.administrator(), null, second.id()))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
    }

    // --- Two at the same time ---

    private List<Object> race(List<Callable<Object>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (Throwable failure) {
                        return failure;
                    }
                }));
            }
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get());
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void twoApprovalsAtTheSameTimeApproveOnceAndTheOtherSeesItWasDecided() throws Exception {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        AuthenticatedActor second = actorOf(pay.institution(), "administrator");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", requested.id()),
                () -> approve(second, "ap-b", requested.id())));

        assertThat(outcomes).filteredOn(outcome -> outcome instanceof CreditTransferView).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome instanceof Throwable).singleElement()
                .isInstanceOf(CreditTransferAlreadyDecidedException.class);
        assertThat(transfersPosted(pay)).isEqualTo(1);
        assertThat(decisions(pay)).isEqualTo(1);
        assertThat(covered(pay, chargeOf(pay, 1))).isEqualTo(hnl("300.00"));
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    @Test
    void twoTransfersThatTogetherExceedTheCreditApproveOnlyWhatFits() throws Exception {
        Pay pay = siblings();
        CreditTransferView first = request(pay, "rq-1", "300.00");
        CreditTransferView second = request(pay, "rq-2", "300.00");
        AuthenticatedActor other = actorOf(pay.institution(), "administrator");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", first.id()),
                () -> approve(other, "ap-b", second.id())));

        assertThat(outcomes).filteredOn(outcome -> outcome instanceof CreditTransferView).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome instanceof Throwable).singleElement()
                .isInstanceOf(TransferExceedsAvailableException.class);
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
        assertThat(transfersPosted(pay)).isEqualTo(1);
    }

    @Test
    void anApprovalAtTheSameTimeAsACreditApplicationNeverGivesMoreCreditThanThePaymentsHad() throws Exception {
        Pay pay = siblings();
        accrue(pay.env(), "mar", MARCH);
        CreditTransferView requested = request(pay, "rq-1", "300.00");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", requested.id()),
                () -> applyCredit().apply(pay.cashier(), request(), "k-apply", pay.student(0), "HNL")));

        // Either order is right: the transfer first leaves 200.00 for the application, the application first leaves nothing for the
        // transfer, which is the refusal of the rule and not a failure. Never more than the 1,380.00 of the payment is allocated.
        assertThat(outcomes.get(0)).as("the approval: %s", outcomes).satisfiesAnyOf(
                approved -> assertThat(approved).isInstanceOf(CreditTransferView.class),
                refused -> assertThat(refused).isInstanceOf(TransferExceedsAvailableException.class));
        assertThat(outcomes.get(1)).as("the application: %s", outcomes).satisfiesAnyOf(
                applied -> assertThat(applied).isInstanceOf(CreditApplicationView.class),
                refused -> assertThat(refused).isInstanceOf(NothingToApplyException.class));
        assertThat(decimal(pay.institution(), "select coalesce(sum(amount), 0) from payments_payment_allocation where "
                + "institution_id = ?", pay.institution()).compareTo(new BigDecimal("1380.00"))).isLessThanOrEqualTo(0);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        assertThat(available(pay, 0).add(decimal(pay.institution(), "select coalesce(sum(a.amount), 0) from "
                + "payments_payment_allocation a where a.institution_id = ?", pay.institution())).compareTo(new BigDecimal("1380.00")))
                .as("credit plus allocations never exceed what was paid").isLessThanOrEqualTo(0);
    }

    // --- Isolation between institutions ---

    @Test
    void anotherInstitutionNeitherSeesNorDecidesTheRequest() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        approve(pay.administrator(), "ap-1", requested.id());
        Pay other = seedPayments(1, "800.00", "10");

        assertThatThrownBy(() -> viewCreditTransfers().get(other.administrator(), request(), requested.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> approve(other.administrator(), "ap-x", requested.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> decideCreditTransfer().reject(other.administrator(), request(), "rj-x", requested.id(), NO))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(viewCreditTransfers().list(other.administrator(), request(), new TransferFilter(null, null),
                new PageRequest(0, 50, "requestedAt", false)).total()).isZero();
        for (String table : List.of("payments_credit_transfer_request", "payments_credit_transfer_decision",
                "payments_credit_transfer_line")) {
            assertThat(countVisibleAsApplication(other.institution(), table)).as(table).isZero();
            assertThat(countVisibleAsApplication(pay.institution(), table)).as(table).isPositive();
        }
    }

    // --- The reversal afterwards ---

    @Test
    void aPaymentWhoseCreditWasTransferredIsNotReversedWhetherRequestedBeforeOrAfter() throws SQLException {
        Pay pay = siblings();
        UUID payment = firstPayment(pay);
        PaymentReversalView early = requestReversal().request(pay.accountant(), request(), "rv-early", payment,
                "Cobro duplicado del mismo recibo de caja");
        approve(pay.administrator(), "ap-1", request(pay, "rq-1", "300.00").id());

        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), "rv-late", payment,
                "Cobro duplicado del mismo recibo de caja")).as("a new request").isInstanceOf(CreditTransferredException.class);
        assertThatThrownBy(() -> decideReversal().approve(pay.administrator(), request(), "rv-ap", early.id()))
                .as("the approval of a request made before").isInstanceOf(CreditTransferredException.class);

        assertThat(getPayment().get(pay.accountant(), request(), payment).status()).isEqualTo("confirmed");
        assertThat(count(pay, "select count(*) from ledger_transaction where institution_id = ? and kind = 'REVERSAL'")).isZero();
        assertThatThrownBy(() -> ownerExec(pay, "update payments_payment set status = 'reversed' where institution_id = ? and id = ?",
                pay.institution(), payment)).as("and the database refuses it too").isInstanceOf(SQLException.class);
    }

    @Test
    void aReversalApprovedAtTheSameTimeAsATransferNeverLetsBothHappen() throws Exception {
        for (int r = 0; r < 3; r++) {
            final int round = r;
            Pay pay = siblings();
            UUID payment = firstPayment(pay);
            UUID reversal = requestReversal().request(pay.accountant(), request(), "rv-" + round, payment,
                    "Cobro duplicado del mismo recibo de caja").id();
            CreditTransferView requested = request(pay, "rq-" + round, "300.00");
            AuthenticatedActor second = actorOf(pay.institution(), "administrator");

            List<Object> outcomes = race(List.of(
                    () -> decideReversal().approve(pay.administrator(), request(), "rva-" + round, reversal),
                    () -> approve(second, "ap-" + round, requested.id())));

            // Either order is right: the reversal first leaves no credit to transfer, the transfer first makes the payment
            // irreversible. Never both: a reversed payment whose credit paid the sibling's charges.
            assertThat(outcomes).as("round %s: %s", round, outcomes).filteredOn(outcome -> outcome instanceof Throwable)
                    .singleElement().satisfiesAnyOf(
                            refused -> assertThat(refused).isInstanceOf(CreditTransferredException.class),
                            refused -> assertThat(refused).isInstanceOf(TransferExceedsAvailableException.class));
            String status = getPayment().get(pay.accountant(), request(), payment).status();
            assertThat(status.equals("reversed") && transfersPosted(pay) > 0).as("round %s: reversed and transferred", round).isFalse();
            assertThat(covered(pay, chargeOf(pay, 1))).as("round %s", round)
                    .isEqualTo(transfersPosted(pay) > 0 ? hnl("300.00") : hnl("0.00"));
            assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        }
    }

    @Test
    void aPaymentWhoseCreditWasNotTransferredStillReversesAsBefore() throws SQLException {
        Pay pay = siblings();
        approve(pay.administrator(), "ap-1", request(pay, "rq-1", "300.00").id());
        // The transfer took its 300.00 from the first payment; a later payment of the source gave nothing to anybody.
        PaymentDetail later = cashPayment(pay, 0, "100.00");
        UUID requested = requestReversal().request(pay.accountant(), request(), "rv-1", later.id(),
                "Cobro duplicado del mismo recibo de caja").id();

        PaymentReversalView done = decideReversal().approve(pay.administrator(), request(), "rv-ap", requested);

        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(getPayment().get(pay.accountant(), request(), later.id()).status()).isEqualTo("reversed");
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    // --- What the database repeats, by SQL as the owner (bound by every trigger) ---

    private void ownerExec(Pay pay, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, sql, parameters);
            c.commit();
        }
    }

    private void ownerExecAs(Pay pay, UUID actor, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, "select set_config('app.actor_id', ?, true)", actor.toString());
            exec(c, sql, parameters);
            c.commit();
        }
    }

    @Test
    void theDatabaseRefusesToEditOrDeleteATransferItsDecisionOrItsLineAndATruncate() throws SQLException {
        Pay pay = siblings();
        approve(pay.administrator(), "ap-1", request(pay, "rq-1", "300.00").id());

        for (String sql : List.of("update payments_credit_transfer_request set amount = 1 where institution_id = ?",
                "delete from payments_credit_transfer_request where institution_id = ?",
                "update payments_credit_transfer_decision set decided_at = now() where institution_id = ?",
                "delete from payments_credit_transfer_decision where institution_id = ?",
                "update payments_credit_transfer_line set position = 9 where institution_id = ?",
                "delete from payments_credit_transfer_line where institution_id = ?",
                "truncate payments_credit_transfer_line", "truncate payments_credit_transfer_decision",
                "truncate payments_credit_transfer_request")) {
            assertThatThrownBy(() -> ownerExec(pay, sql, sql.startsWith("truncate") ? new Object[0] : new Object[] {pay.institution()}))
                    .as(sql).isInstanceOf(SQLException.class);
        }
        assertThat(count(pay, "select count(*) from payments_credit_transfer_line where institution_id = ?")).isEqualTo(1);
        assertThat(decisions(pay)).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesARequestNotWrittenByItsAuthorOrForTheSameStudent() throws SQLException {
        Pay pay = siblings();
        String insert = "insert into payments_credit_transfer_request (institution_id, id, from_student_id, to_student_id, currency, "
                + "amount, reason, requested_by, request_key, request_hash) values (?, ?, ?, ?, 'HNL', 10, ?, ?, ?, ?)";

        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pay.student(0), pay.student(1), WHY, pay.accountant().accountId(), "raw-1", HASH))
                .as("written by another account").isInstanceOf(SQLException.class)
                .hasMessageContaining("a request is written by its author");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pay.student(0), pay.student(0), WHY, pay.accountant().accountId(), "raw-2", HASH))
                .as("the same student").isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pay.student(0), pay.student(1), "corto", pay.accountant().accountId(), "raw-3", HASH))
                .as("a reason that is too short").isInstanceOf(SQLException.class);
        assertThat(count(pay, "select count(*) from payments_credit_transfer_request where institution_id = ?")).isZero();
    }

    @Test
    void theDatabaseRefusesADecisionByTheRequesterOutOfTimeOrWithoutItsPosting() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        String reject = "insert into payments_credit_transfer_decision (institution_id, id, request_id, decision, reason, decided_by, "
                + "decided_at, request_key, request_hash) values (?, ?, ?, 'REJECTED', ?, ?, ?, ?, ?)";
        String approve = "insert into payments_credit_transfer_decision (institution_id, id, request_id, decision, "
                + "ledger_transaction_id, decided_by, request_key, request_hash) values (?, ?, ?, 'APPROVED', ?, ?, ?, ?)";

        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), reject, pay.institution(), UUID.randomUUID(),
                requested.id(), NO, pay.accountant().accountId(), java.sql.Timestamp.from(Instant.now()), "raw-1", HASH))
                .as("the one who requested it").isInstanceOf(SQLException.class)
                .hasMessageContaining("the one who requests a transfer never approves or rejects it");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), reject, pay.institution(), UUID.randomUUID(),
                requested.id(), NO, pay.administrator().accountId(),
                java.sql.Timestamp.from(requested.requestedAt().plus(Duration.ofHours(73))), "raw-2", HASH))
                .as("more than 72 hours later").isInstanceOf(SQLException.class)
                .hasMessageContaining("a request is decided within 72 hours of its request");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), reject, pay.institution(), UUID.randomUUID(),
                requested.id(), NO, pay.cashier().accountId(), java.sql.Timestamp.from(Instant.now()), "raw-3", HASH))
                .as("written by another account").isInstanceOf(SQLException.class)
                .hasMessageContaining("a decision is written by its author");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), approve, pay.institution(), UUID.randomUUID(),
                requested.id(), UUID.randomUUID(), pay.administrator().accountId(), "raw-4", HASH))
                .as("an approval without the CREDIT_TRANSFER of this transaction").isInstanceOf(SQLException.class)
                .hasMessageContaining("an approval names the CREDIT_TRANSFER that this database transaction posted");
        assertThat(decisions(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesACreditTransferOfTheLedgerThatNoApprovalNames() throws SQLException {
        Pay pay = siblings();
        UUID transaction = UUID.randomUUID();
        UUID fromAccount = firstId(pay.institution(), "select s.id from ledger_student_account s where s.institution_id = ? "
                + "and s.student_id = ?", pay.institution(), pay.student(0));

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                exec(c, "insert into ledger_transaction (institution_id, id, kind, effective_on, source_module, idempotency_key, "
                        + "payload_hash, created_by, reason) values (?, ?, 'CREDIT_TRANSFER', current_date, 'payments', ?, ?, ?, ?)",
                        pay.institution(), transaction, "raw:" + transaction, HASH, pay.administrator().accountId(),
                        "Credit transferred: see payments_credit_transfer");
                exec(c, "insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, "
                        + "side, amount, currency) values (?, ?, ?, 1, ?, ?, 'DEBIT', 10, 'HNL')", pay.institution(),
                        UUID.randomUUID(), transaction, pay.env().receivable(), fromAccount);
                exec(c, "insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, "
                        + "side, amount, currency) values (?, ?, ?, 2, ?, ?, 'CREDIT', 10, 'HNL')", pay.institution(),
                        UUID.randomUUID(), transaction, pay.env().receivable(), fromAccount);
                c.commit();
            }
        }).as("no credit moves to another student without a second person").isInstanceOf(SQLException.class)
                .hasMessageContaining("a credit transfer of the ledger is the result of an approved request");
        assertThat(transfersPosted(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesAnAllocationToAChargeOfAnotherStudentWithoutAnApprovedTransferOfThatTransaction() throws SQLException {
        Pay pay = siblings();
        UUID payment = firstPayment(pay);
        UUID siblingCharge = chargeOf(pay, 1);
        String insert = "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) "
                + "values (?, ?, ?, ?, 100, 'HNL')";

        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), insert, pay.institution(), UUID.randomUUID(), payment,
                siblingCharge)).as("siblings or not, no approved transfer").isInstanceOf(SQLException.class)
                .hasMessageContaining("a payment is allocated to a charge of its own student, in its own currency");
        // A transfer approved before is no permission for a later transaction.
        approve(pay.administrator(), "ap-1", request(pay, "rq-1", "100.00").id());
        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), insert, pay.institution(), UUID.randomUUID(), payment,
                siblingCharge)).as("an approval of an earlier transaction").isInstanceOf(SQLException.class);
        assertThat(allocations(pay)).as("the allocation of the payment itself and the transferred one").isEqualTo(2);
    }

    @Test
    void theDatabaseRefusesALineThatClaimsAnAllocationOfARegistrationOrOfAnotherPair() throws SQLException {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "300.00");
        approve(pay.administrator(), "ap-1", requested.id());
        UUID decision = firstId(pay.institution(), "select id from payments_credit_transfer_decision where institution_id = ?",
                pay.institution());
        UUID registration = firstId(pay.institution(), "select id from payments_payment_allocation where institution_id = ? and "
                + "payment_id = ? and charge_id = ?", pay.institution(), firstPayment(pay), chargeOf(pay, 0));

        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), "insert into payments_credit_transfer_line "
                + "(institution_id, decision_id, allocation_id, position) values (?, ?, ?, 2)", pay.institution(), decision,
                registration)).as("an allocation of the registration of the payment itself").isInstanceOf(SQLException.class)
                .hasMessageContaining("a transfer links only allocations");
        assertThat(count(pay, "select count(*) from payments_credit_transfer_line where institution_id = ?")).isEqualTo(1);
    }

    // Database guards and races, from the independent verification of this cut.

    private long deadlocks(Pay pay) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution());
                var st = c.createStatement()) {
            var rs = st.executeQuery("select deadlocks from pg_stat_database where datname = current_database()");
            rs.next();
            long d = rs.getLong(1);
            c.rollback();
            return d;
        }
    }

    /** Two siblings that each hold 500.00 of credit and each owe the 880.00 of March. */
    private Pay mutualSiblings() throws SQLException {
        Pay pay = siblings();
        cashPayment(pay, 1, "1380.00");
        accrue(pay.env(), "mar", MARCH);
        return pay;
    }

    @Test
    void approvalsInOppositeDirectionsNeverDeadlock() throws Exception {
        for (int round = 0; round < 4; round++) {
            Pay pay = mutualSiblings();
            CreditTransferView ab = request(pay, "rq-ab", "300.00");
            CreditTransferView ba = requestCreditTransfer().request(pay.accountant(), request(), "rq-ba", pay.student(1),
                    pay.student(0), "300.00", WHY);
            AuthenticatedActor other = actorOf(pay.institution(), "administrator");
            Thread.sleep(1500);
            long before = deadlocks(pay);
            List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-ab", ab.id()),
                    () -> approve(other, "ap-ba", ba.id())));
            assertThat(outcomes).as("round %s: %s", round, outcomes).allMatch(o -> o instanceof CreditTransferView);
            Thread.sleep(1500);
            assertThat(deadlocks(pay)).as("deadlocks detected by PostgreSQL in round %s", round).isEqualTo(before);
            assertThat(transfersPosted(pay)).isEqualTo(2);
            assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
            assertThat(available(pay, 1)).isEqualByComparingTo("200.00");
            assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        }
    }

    @Test
    void anApprovalRacingARegistrationForTheSiblingNeverOverAllocates() throws Exception {
        Pay pay = siblings();
        CreditTransferView requested = request(pay, "rq-1", "500.00");
        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", requested.id()),
                () -> cashPayment(pay, 1, "880.00")));
        assertThat(covered(pay, chargeOf(pay, 1)).compareTo(hnl("880.00"))).as("%s", outcomes).isLessThanOrEqualTo(0);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    /** Posts by SQL, as the owner in one transaction, a complete approval of {@code transfer} (100.00) and returns its decision id. */
    private UUID sqlApproval(Connection c, Pay pay, UUID transfer, UUID approver, String amount) throws SQLException {
        UUID transaction = UUID.randomUUID();
        UUID decision = UUID.randomUUID();
        UUID fromAccount = firstId(pay.institution(), "select id from ledger_student_account where institution_id = ? and student_id = ?",
                pay.institution(), pay.student(0));
        UUID toAccount = firstId(pay.institution(), "select id from ledger_student_account where institution_id = ? and student_id = ?",
                pay.institution(), pay.student(1));
        exec(c, "select set_config('app.actor_id', ?, true)", approver.toString());
        exec(c, "insert into ledger_transaction (institution_id, id, kind, effective_on, source_module, source_ref_id, idempotency_key, "
                + "payload_hash, created_by, reason) values (?, ?, 'CREDIT_TRANSFER', (clock_timestamp() at time zone "
                + "'America/Tegucigalpa')::date, 'payments', ?, ?, ?, ?, 'Credit transferred: see payments_credit_transfer')",
                pay.institution(), transaction, transfer, "raw:" + transaction, HASH, approver);
        exec(c, "insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, side, amount, "
                + "currency) values (?, ?, ?, 1, ?, ?, 'DEBIT', " + amount + ", 'HNL')", pay.institution(), UUID.randomUUID(),
                transaction, pay.env().receivable(), fromAccount);
        exec(c, "insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, side, amount, "
                + "currency) values (?, ?, ?, 2, ?, ?, 'CREDIT', " + amount + ", 'HNL')", pay.institution(), UUID.randomUUID(),
                transaction, pay.env().receivable(), toAccount);
        exec(c, "insert into payments_credit_transfer_decision (institution_id, id, request_id, decision, ledger_transaction_id, "
                + "decided_by, request_key, request_hash) values (?, ?, ?, 'APPROVED', ?, ?, ?, ?)", pay.institution(), decision,
                transfer, transaction, approver, "raw-" + decision, HASH);
        return decision;
    }

    private void allocateAndLink(Connection c, Pay pay, UUID payment, UUID charge, String amount, UUID decision, int position)
            throws SQLException {
        UUID allocation = UUID.randomUUID();
        exec(c, "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) values "
                + "(?, ?, ?, ?, " + amount + ", 'HNL')", pay.institution(), allocation, payment, charge);
        exec(c, "insert into payments_credit_transfer_line (institution_id, decision_id, allocation_id, position) values (?, ?, ?, ?)",
                pay.institution(), decision, allocation, position);
    }

    private UUID secondPayment(Pay pay) throws SQLException {
        return firstId(pay.institution(), "select id from payments_payment where institution_id = ? and student_id = ? "
                + "order by registered_at desc limit 1", pay.institution(), pay.student(0));
    }

    private UUID marchChargeOf(Pay pay, int student) throws SQLException {
        return firstId(pay.institution(), "select id from charges_charge where institution_id = ? and student_id = ? "
                + "order by period_start desc limit 1", pay.institution(), pay.student(student));
    }

    @Test
    void theDatabaseAcceptsACompleteApprovalWrittenDirectly() throws SQLException {
        Pay pay = siblings();
        CreditTransferView second = request(pay, "rq-2", "100.00");
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            UUID decision = sqlApproval(c, pay, second.id(), pay.administrator().accountId(), "100");
            allocateAndLink(c, pay, firstPayment(pay), chargeOf(pay, 1), "100", decision, 1);
            c.commit();
        }
        assertThat(transfersPosted(pay)).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesALineAddedToADecisionOfAnEarlierTransaction() throws SQLException {
        Pay pay = siblings();
        cashPayment(pay, 0, "200.00");
        accrue(pay.env(), "mar", MARCH);
        CreditTransferView first = request(pay, "rq-1", "100.00");
        approve(pay.administrator(), "ap-1", first.id());
        UUID earlier = firstId(pay.institution(), "select id from payments_credit_transfer_decision where institution_id = ?",
                pay.institution());
        CreditTransferView second = request(pay, "rq-2", "100.00");
        long allocationsBefore = allocations(pay);

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                UUID decision = sqlApproval(c, pay, second.id(), pay.administrator().accountId(), "100");
                allocateAndLink(c, pay, firstPayment(pay), marchChargeOf(pay, 1), "100", decision, 1);
                allocateAndLink(c, pay, secondPayment(pay), chargeOf(pay, 1), "50", earlier, 2);
                c.commit();
            }
        }).isInstanceOf(SQLException.class).hasMessageContaining("a line is added only in the transaction of its approval");
        assertThat(allocations(pay)).isEqualTo(allocationsBefore);
        assertThat(transfersPosted(pay)).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesAnUnlinkedCrossStudentAllocationAtCommit() throws SQLException {
        Pay pay = siblings();
        cashPayment(pay, 0, "200.00");
        CreditTransferView second = request(pay, "rq-2", "100.00");
        long allocationsBefore = allocations(pay);
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                UUID decision = sqlApproval(c, pay, second.id(), pay.administrator().accountId(), "100");
                allocateAndLink(c, pay, firstPayment(pay), chargeOf(pay, 1), "100", decision, 1);
                exec(c, "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) values "
                        + "(?, ?, ?, ?, 50, 'HNL')", pay.institution(), UUID.randomUUID(), secondPayment(pay), chargeOf(pay, 1));
                c.commit();
            }
        }).isInstanceOf(SQLException.class);
        assertThat(allocations(pay)).isEqualTo(allocationsBefore);
    }

    @Test
    void theDatabaseRefusesAnApprovalWhoseLinesDoNotSumToItsAmount() throws SQLException {
        Pay pay = siblings();
        CreditTransferView second = request(pay, "rq-2", "100.00");
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                UUID decision = sqlApproval(c, pay, second.id(), pay.administrator().accountId(), "100");
                allocateAndLink(c, pay, firstPayment(pay), chargeOf(pay, 1), "60", decision, 1);
                c.commit();
            }
        }).isInstanceOf(SQLException.class).hasMessageContaining("a credit transfer is the sum of the allocations linked to it");
        assertThat(transfersPosted(pay)).isZero();
    }

    @Test
    void theDatabaseChecksTheSumAgainForALineAddedAfterTheCheckWasRunEarly() throws SQLException {
        Pay pay = siblings();
        cashPayment(pay, 0, "200.00");
        CreditTransferView second = request(pay, "rq-2", "100.00");
        long allocationsBefore = allocations(pay);
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                UUID decision = sqlApproval(c, pay, second.id(), pay.administrator().accountId(), "100");
                allocateAndLink(c, pay, firstPayment(pay), chargeOf(pay, 1), "100", decision, 1);
                exec(c, "set constraints payments_credit_transfer_is_whole_trg immediate");
                allocateAndLink(c, pay, secondPayment(pay), chargeOf(pay, 1), "50", decision, 2);
                c.commit();
            }
        }).isInstanceOf(SQLException.class).hasMessageContaining("a credit transfer is the sum of the allocations linked to it");
        assertThat(allocations(pay)).isEqualTo(allocationsBefore);
        assertThat(transfersPosted(pay)).isZero();
    }

    @Test
    void anotherInstitutionSeesNoTransferRowsAndThePortalHasNoGrants() throws SQLException {
        Pay pay = siblings();
        approve(pay.administrator(), "ap-1", request(pay, "rq-1", "100.00").id());
        Pay other = seedPayments(1, "800.00", "10");
        try (Connection c = StaffRoleFixtures.ownerTransaction(other.institution()); var st = c.createStatement()) {
            for (String t : List.of("payments_credit_transfer_request", "payments_credit_transfer_decision", "payments_credit_transfer_line")) {
                var rs = st.executeQuery("select count(*) from " + t);
                rs.next();
                assertThat(rs.getLong(1)).as(t).isZero();
            }
            var rs = st.executeQuery("select count(*) from information_schema.role_table_grants where grantee = 'confia_portal_app' "
                    + "and table_name like 'payments_credit_transfer%'");
            rs.next();
            assertThat(rs.getLong(1)).isZero();
            c.rollback();
        }
    }
}
