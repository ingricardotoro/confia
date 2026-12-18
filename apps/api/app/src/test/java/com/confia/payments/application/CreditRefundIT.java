package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.cashbox.application.CloseSession;
import com.confia.cashbox.application.SessionDetails;
import com.confia.cashbox.domain.CashExpectedNegativeException;
import com.confia.cashbox.infrastructure.JooqCashApprovalRepository;
import com.confia.cashbox.infrastructure.JooqCashCloseRepository;
import com.confia.cashbox.infrastructure.JooqCashMovementRepository;
import com.confia.cashbox.infrastructure.JooqCashSessionRepository;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.application.CreditViews.CreditApplicationView;
import com.confia.payments.domain.ApprovalExpiredException;
import com.confia.payments.domain.CashSessionNotOpenException;
import com.confia.payments.domain.CreditRefundAlreadyDecidedException;
import com.confia.payments.domain.CreditRefundNotApprovedException;
import com.confia.payments.domain.CreditRefundedException;
import com.confia.payments.domain.IdempotencyKeyRequiredException;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.NotAGuardianOfStudentException;
import com.confia.payments.domain.NothingToApplyException;
import com.confia.payments.domain.PostingAccountsIncompleteException;
import com.confia.payments.domain.RefundExceedsAvailableException;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.SelfApprovalForbiddenException;
import com.confia.payments.domain.TransferExceedsAvailableException;
import com.confia.shared.infrastructure.JooqAuditLogWriter;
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
 * The refund of the credit balance of a student to a guardian against a real PostgreSQL (docs/cortes/payments-credit-refund.md): the
 * request that touches nothing, the approval by ANOTHER person that reserves the amount from the payments oldest first, the
 * rejection, the cancellation that releases it, the 72 hours, the delivery that posts the REFUND and, for cash, takes the money out of
 * the open session of the cashier, the permanent keys, the races between approvals, applications, transfers, cancellations and
 * closes, the isolation between institutions, the reversal of a payment whose credit is held, and the rules the database repeats in
 * triggers. The institution is seeded with a fictional concept of 800.00 and a fictional 10 % tax, so each charge is 880.00 and a
 * payment of 1,380.00 leaves the 500.00 of the acceptance criterion. Accounts, prices and people are fictional.
 */
class CreditRefundIT extends PaymentsFixture {

    private static final String WHY = "El encargado pide la devolucion del saldo";
    private static final String NO = "No corresponde: el encargado pidio otra cosa";
    private static final String HASH = "a".repeat(64);

    private UUID guardian;

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    /** Two students that share a guardian, each with the charge of February (880.00): the first one paid 1,380.00 (500.00 credit). */
    private Pay credit() throws SQLException {
        Pay pay = seedPayments(2, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        guardian = guardian(pay);
        link(pay, guardian, pay.student(0));
        link(pay, guardian, pay.student(1));
        cashPayment(pay, 0, "1380.00");
        return pay;
    }

    private UUID guardian(Pay pay) throws SQLException {
        UUID created = UUID.randomUUID();
        ownerExec(pay, "insert into guardians_guardian (institution_id, id, guardian_code, first_name, last_name) "
                + "values (?, ?, ?, 'Tutora', 'De Prueba')", pay.institution(), created,
                "G-" + created.toString().substring(0, 8));
        return created;
    }

    private void link(Pay pay, UUID who, UUID student) throws SQLException {
        ownerExec(pay, "insert into guardians_guardian_student (institution_id, id, guardian_id, student_id, relationship, "
                + "financial_responsibility_percent, valid_from, created_by) values (?, ?, ?, ?, 'MOTHER', 100, "
                + "date '2026-01-01', ?)", pay.institution(), UUID.randomUUID(), who, student, pay.administrator().accountId());
    }

    private PaymentDetail cashPayment(Pay pay, int student, String amount) {
        return registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(student), amount));
    }

    private CreditRefundView ask(Pay pay, String key, String method, String amount) {
        return requestCreditRefund().request(pay.accountant(), request(), key, pay.student(0), guardian, method, amount, WHY);
    }

    private CreditRefundView approve(AuthenticatedActor approver, String key, UUID refund) {
        return decideCreditRefund().approve(approver, request(), key, refund);
    }

    private CreditRefundView cancel(AuthenticatedActor by, String key, UUID refund) {
        return decideCreditRefund().cancel(by, request(), key, refund, NO);
    }

    /** A refund asked by the accountant and approved by the administrator. */
    private CreditRefundView approved(Pay pay, String method, String amount) {
        String suffix = UUID.randomUUID().toString();
        return approve(pay.administrator(), "ap-" + suffix, ask(pay, "rq-" + suffix, method, amount).id());
    }

    private CreditRefundView deliverCash(AuthenticatedActor cashier, String key, UUID refund) {
        return deliverCreditRefund().deliverCash(cashier, request(), key, refund);
    }

    private CreditRefundView deliverTransfer(AuthenticatedActor by, String key, UUID refund) {
        return deliverCreditRefund().deliverTransfer(by, request(), key, refund, "BAC Credomatic", "TRF-0001234");
    }

    private BigDecimal available(Pay pay, int student) {
        return viewCredit().view(pay.cashier(), request(), pay.student(student)).credits().stream()
                .map(credit -> credit.available().amount()).findFirst().orElse(BigDecimal.ZERO);
    }

    private long count(Pay pay, String sql, Object... parameters) throws SQLException {
        Object[] all = new Object[parameters.length + 1];
        all[0] = pay.institution();
        System.arraycopy(parameters, 0, all, 1, parameters.length);
        return scalar(pay.institution(), sql, all);
    }

    private long refundsPosted(Pay pay) throws SQLException {
        return count(pay, "select count(*) from ledger_transaction where institution_id = ? and kind = 'REFUND'");
    }

    private long ledgerTransactions(Pay pay) throws SQLException {
        return count(pay, "select count(*) from ledger_transaction where institution_id = ?");
    }

    private long refundOuts(Pay pay) throws SQLException {
        return count(pay, "select count(*) from cashbox_movement where institution_id = ? and type = 'refund_out'");
    }

    private long allocations(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_payment_allocation where institution_id = ?");
    }

    private long decisions(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_credit_refund_decision where institution_id = ?");
    }

    private long deliveries(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_credit_refund_delivery where institution_id = ?");
    }

    private long audits(Pay pay, String action) throws SQLException {
        return count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = ?", action);
    }

    /** The expected cash of the open session of the cashier: the float plus its movements, refund_out subtracting. */
    private BigDecimal expectedCash(Pay pay, AuthenticatedActor cashier) throws SQLException {
        return decimal(pay.institution(), "select s.opening_float + coalesce(sum(case when m.type in ('withdrawal', 'payment_out', "
                + "'refund_out') then -m.amount else m.amount end), 0) from cashbox_session s left join cashbox_movement m on "
                + "m.institution_id = s.institution_id and m.session_id = s.id where s.institution_id = ? and s.cashier_id = ? "
                + "and s.status = 'open' group by s.id, s.opening_float", pay.institution(), cashier.accountId());
    }

    private UUID firstPayment(Pay pay) throws SQLException {
        return firstId(pay.institution(), "select id from payments_payment where institution_id = ? and student_id = ? "
                + "order by registered_at limit 1", pay.institution(), pay.student(0));
    }

    private UUID marchChargeOf(Pay pay, int student) throws SQLException {
        return firstId(pay.institution(), "select id from charges_charge where institution_id = ? and student_id = ? "
                + "order by period_start desc limit 1", pay.institution(), pay.student(student));
    }

    private Clock at(Instant instant) {
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    // --- The acceptance criterion of the cut ---

    @Test
    void theAcceptanceExampleRefunds300InCashOfThe500AndTheCashierHandsItOver() throws SQLException {
        Pay pay = credit();
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("-500.00");
        BigDecimal cashBefore = expectedCash(pay, pay.cashier());
        long ledgerBefore = ledgerTransactions(pay);
        long allocationsBefore = allocations(pay);

        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");

        assertThat(requested.status()).isEqualTo("PENDING");
        assertThat(requested.method()).isEqualTo("CASH");
        assertThat(requested.amount()).isEqualTo(hnl("300.00"));
        assertThat(requested.studentId()).isEqualTo(pay.student(0));
        assertThat(requested.guardianId()).isEqualTo(guardian);
        assertThat(requested.requestedBy()).isEqualTo(pay.accountant().accountId());
        assertThat(requested.studentCode()).isNotBlank();
        assertThat(requested.lines()).isEmpty();
        assertThat(ledgerTransactions(pay)).as("a pending request touches no ledger").isEqualTo(ledgerBefore);
        assertThat(available(pay, 0)).as("and reserves nothing").isEqualByComparingTo("500.00");

        CreditRefundView approved = approve(pay.administrator(), "ap-1", requested.id());

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decision().decidedBy()).isEqualTo(pay.administrator().accountId());
        assertThat(approved.lines()).singleElement().satisfies(line -> {
            assertThat(line.paymentId()).isEqualTo(firstPayment(pay));
            assertThat(line.amount()).isEqualTo(hnl("300.00"));
        });
        assertThat(available(pay, 0)).as("the available credit is now 200.00").isEqualByComparingTo("200.00");
        assertThat(ledgerTransactions(pay)).as("the approval writes no entry").isEqualTo(ledgerBefore);
        assertThat(refundOuts(pay)).as("and touches no cash").isZero();
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("-500.00");
        assertThat(allocations(pay)).isEqualTo(allocationsBefore);

        CreditRefundView delivered = deliverCash(pay.cashier(), "dl-1", requested.id());

        assertThat(delivered.status()).isEqualTo("DELIVERED");
        assertThat(delivered.delivery().deliveredBy()).isEqualTo(pay.cashier().accountId());
        assertThat(delivered.delivery().ledgerTransactionId()).isNotNull();
        assertThat(delivered.delivery().cashSessionId()).isNotNull();
        assertThat(delivered.delivery().cashMovementId()).isNotNull();
        assertThat(delivered.delivery().bankName()).isNull();
        assertThat(refundOuts(pay)).isEqualTo(1);
        assertThat(decimal(pay.institution(), "select amount from cashbox_movement where institution_id = ? and type = 'refund_out'",
                pay.institution())).isEqualByComparingTo("300.00");
        assertThat(expectedCash(pay, pay.cashier())).as("the expected cash falls by the 300.00")
                .isEqualByComparingTo(cashBefore.subtract(new BigDecimal("300.00")));
        assertThat(refundsPosted(pay)).isEqualTo(1);
        assertThat(ledgerTransactions(pay)).isEqualTo(ledgerBefore + 1);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).as("balanced").isEmpty();
        assertThat(decimal(pay.institution(), "select e.amount from ledger_entry e join ledger_transaction t on t.institution_id = "
                + "e.institution_id and t.id = e.transaction_id join ledger_student_account s on s.institution_id = e.institution_id "
                + "and s.id = e.student_account_id where t.institution_id = ? and t.kind = 'REFUND' and e.side = 'DEBIT' and "
                + "s.student_id = '" + pay.student(0) + "'", pay.institution())).as("debit to the sub-account of the student")
                .isEqualByComparingTo("300.00");
        assertThat(decimal(pay.institution(), "select e.amount from ledger_entry e join ledger_transaction t on t.institution_id = "
                + "e.institution_id and t.id = e.transaction_id where t.institution_id = ? and t.kind = 'REFUND' and e.side = "
                + "'CREDIT' and e.account_id = '" + pay.cashAccount() + "'", pay.institution())).as("credit to cash")
                .isEqualByComparingTo("300.00");
        assertThat(owed(pay, pay.student(0))).as("the balance of the student moved by the 300.00").isEqualByComparingTo("-200.00");
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
        assertThat(audits(pay, "payments.credit.refund_requested")).isEqualTo(1);
        assertThat(audits(pay, "payments.credit.refund_approved")).isEqualTo(1);
        assertThat(audits(pay, "payments.credit.refunded")).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and (after_value::text like ? "
                + "or before_value::text like ?)", "%" + WHY + "%", "%" + WHY + "%"))
                .as("the typed reason never reaches the trail").isZero();
        assertThat(viewCreditRefunds().get(pay.accountant(), request(), requested.id()).status()).isEqualTo("DELIVERED");
    }

    @Test
    void aTransferIsDeliveredWithItsBankAndReferenceAndCreditsTheBankAccount() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "BANK_TRANSFER", "120.50");
        BigDecimal cashBefore = expectedCash(pay, pay.cashier());

        CreditRefundView delivered = deliverTransfer(pay.accountant(), "dl-1", approved.id());

        assertThat(delivered.status()).isEqualTo("DELIVERED");
        assertThat(delivered.delivery().bankName()).isEqualTo("BAC Credomatic");
        assertThat(delivered.delivery().bankReference()).isEqualTo("TRF-0001234");
        assertThat(delivered.delivery().cashSessionId()).isNull();
        assertThat(refundOuts(pay)).as("a transfer touches no cash").isZero();
        assertThat(expectedCash(pay, pay.cashier())).isEqualByComparingTo(cashBefore);
        assertThat(decimal(pay.institution(), "select e.amount from ledger_entry e join ledger_transaction t on t.institution_id = "
                + "e.institution_id and t.id = e.transaction_id where t.institution_id = ? and t.kind = 'REFUND' and e.side = "
                + "'CREDIT' and e.account_id = '" + pay.bankAccount() + "'", pay.institution())).isEqualByComparingTo("120.50");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("-379.50");
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = 'payments.credit.refunded' "
                + "and after_value::text like '%TRF-0001234%'")).as("the reference reaches the trail only masked").isZero();
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    @Test
    void theWholeCreditCanBeRefundedAndOneCentMoreIsRefused() throws SQLException {
        Pay pay = credit();

        assertThatThrownBy(() -> ask(pay, "rq-0", "CASH", "500.01")).isInstanceOf(RefundExceedsAvailableException.class);
        CreditRefundView whole = approved(pay, "CASH", "500.00");

        assertThat(available(pay, 0)).isEqualByComparingTo("0");
        assertThat(whole.lines()).singleElement().extracting(CreditRefundView.Line::amount).isEqualTo(hnl("500.00"));
        assertThatThrownBy(() -> ask(pay, "rq-1", "CASH", "0.01")).isInstanceOf(RefundExceedsAvailableException.class);
    }

    @Test
    void severalPaymentsGiveOldestFirstAndTheLinesNameEachOne() throws SQLException {
        Pay pay = credit();
        PaymentDetail second = cashPayment(pay, 0, "400.00");

        CreditRefundView approved = approved(pay, "CASH", "700.00");

        assertThat(approved.lines()).hasSize(2);
        assertThat(approved.lines().get(0).paymentId()).isEqualTo(firstPayment(pay));
        assertThat(approved.lines().get(0).amount()).isEqualTo(hnl("500.00"));
        assertThat(approved.lines().get(1).paymentId()).isEqualTo(second.id());
        assertThat(approved.lines().get(1).amount()).isEqualTo(hnl("200.00"));
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
        assertThat(count(pay, "select count(*) from payments_credit_refund_line where institution_id = ?")).isEqualTo(2);
    }

    // --- Who decides, and when ---

    @Test
    void whoRequestedItNeverApprovesOrRejectsItAndNothingIsWritten() throws SQLException {
        Pay pay = credit();
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");

        assertThatThrownBy(() -> approve(pay.accountant(), "ap-self", requested.id()))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> decideCreditRefund().reject(pay.accountant(), request(), "rj-self", requested.id(), NO))
                .isInstanceOf(SelfApprovalForbiddenException.class);

        assertThat(decisions(pay)).isZero();
        assertThat(available(pay, 0)).isEqualByComparingTo("500.00");
        assertThat(viewCreditRefunds().get(pay.accountant(), request(), requested.id()).status()).isEqualTo("PENDING");
    }

    @Test
    void aRejectionNeedsItsReasonReservesNothingAndIsFinal() throws SQLException {
        Pay pay = credit();
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");

        assertThatThrownBy(() -> decideCreditRefund().reject(pay.administrator(), request(), "rj-0", requested.id(), "corto"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        CreditRefundView rejected = decideCreditRefund().reject(pay.administrator(), request(), "rj-1", requested.id(), NO);

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decision().reason()).isEqualTo(NO);
        assertThat(rejected.lines()).isEmpty();
        assertThat(available(pay, 0)).isEqualByComparingTo("500.00");
        assertThat(audits(pay, "payments.credit.refund_rejected")).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and after_value::text like ?",
                "%" + NO + "%")).as("the typed reason never reaches the audit trail").isZero();
        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThatThrownBy(() -> decideCreditRefund().reject(pay.administrator(), request(), "rj-2", requested.id(), NO))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-1", requested.id()))
                .as("a rejected refund is not delivered").isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThat(refundsPosted(pay)).isZero();
    }

    @Test
    void aRequestExpiresAfter72HoursAndExactly72HoursIsStillInTime() throws SQLException {
        Pay pay = credit();
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");
        Instant limit = requested.requestedAt().plus(Duration.ofHours(72));

        assertThatThrownBy(() -> decideCreditRefund(at(limit.plusNanos(1_000))).approve(pay.administrator(), request(), "ap-late",
                requested.id())).isInstanceOf(ApprovalExpiredException.class);
        assertThatThrownBy(() -> decideCreditRefund(at(limit.plusSeconds(1))).reject(pay.administrator(), request(), "rj-late",
                requested.id(), NO)).isInstanceOf(ApprovalExpiredException.class);
        assertThat(decisions(pay)).isZero();
        assertThat(viewCreditRefunds(at(limit.plusSeconds(1))).get(pay.accountant(), request(), requested.id()).status())
                .isEqualTo("EXPIRED");
        assertThat(viewCreditRefunds().list(pay.accountant(), request(), new RefundFilter("PENDING", null),
                new PageRequest(0, 50, "requestedAt", false)).total()).isEqualTo(1);
        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-0", requested.id()))
                .as("an expired request was never approved").isInstanceOf(CreditRefundNotApprovedException.class);

        CreditRefundView approved = decideCreditRefund(at(limit)).approve(pay.administrator(), request(), "ap-limit",
                requested.id());
        assertThat(approved.status()).isEqualTo("APPROVED");
    }

    @Test
    void anApprovedRefundNeverExpiresWhileItWaitsForItsDelivery() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        Instant muchLater = approved.requestedAt().plus(Duration.ofDays(30));

        assertThat(viewCreditRefunds(at(muchLater)).get(pay.accountant(), request(), approved.id()).status()).isEqualTo("APPROVED");
        assertThat(viewCreditRefunds(at(muchLater)).list(pay.accountant(), request(), new RefundFilter("APPROVED", null),
                new PageRequest(0, 50, "requestedAt", false)).total()).isEqualTo(1);
        assertThat(deliverCash(pay.cashier(), "dl-1", approved.id()).status()).isEqualTo("DELIVERED");
    }

    // --- Cancellation ---

    @Test
    void cancellingAnApprovedRefundReleasesTheReservationAndItIsFinal() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");

        assertThatThrownBy(() -> decideCreditRefund().cancel(pay.administrator(), request(), "cn-0", approved.id(), "corto"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        CreditRefundView cancelled = cancel(pay.administrator(), "cn-1", approved.id());

        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(cancelled.cancellation().reason()).isEqualTo(NO);
        assertThat(available(pay, 0)).as("the 300.00 is available again").isEqualByComparingTo("500.00");
        assertThat(audits(pay, "payments.credit.refund_cancelled")).isEqualTo(1);
        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-1", approved.id()))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThatThrownBy(() -> cancel(pay.administrator(), "cn-2", approved.id()))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThatThrownBy(() -> approve(pay.administrator(), "ap-again", approved.id()))
                .as("a cancelled refund is not approved again").isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThat(refundsPosted(pay)).isZero();
        assertThat(refundOuts(pay)).isZero();
        assertThat(ask(pay, "rq-2", "CASH", "500.00").status()).as("and the credit fits a new request").isEqualTo("PENDING");
    }

    @Test
    void aDeliveredRefundIsNotCancelledAndAPendingOneIsNotCancelledEither() throws SQLException {
        Pay pay = credit();
        CreditRefundView pending = ask(pay, "rq-1", "CASH", "100.00");
        CreditRefundView delivered = approved(pay, "CASH", "300.00");
        deliverCash(pay.cashier(), "dl-1", delivered.id());

        assertThatThrownBy(() -> cancel(pay.administrator(), "cn-1", delivered.id()))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThatThrownBy(() -> cancel(pay.administrator(), "cn-2", pending.id()))
                .isInstanceOf(CreditRefundNotApprovedException.class);

        assertThat(count(pay, "select count(*) from payments_credit_refund_cancellation where institution_id = ?")).isZero();
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
    }

    // --- Delivery ---

    @Test
    void aRefundIsDeliveredOnceAndTheSameKeyAnswersTheSameDelivery() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        CreditRefundView first = deliverCash(pay.cashier(), "dl-1", approved.id());

        CreditRefundView replay = deliverCash(pay.cashier(), "dl-1", approved.id());

        assertThat(replay.delivery().deliveredAt()).isEqualTo(first.delivery().deliveredAt());
        assertThat(replay.delivery().ledgerTransactionId()).isEqualTo(first.delivery().ledgerTransactionId());
        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-2", approved.id()))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThatThrownBy(() -> deliverCash(pay.otherCashier(), "dl-1", approved.id()))
                .as("the same key for another cashier").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(refundsPosted(pay)).isEqualTo(1);
        assertThat(refundOuts(pay)).isEqualTo(1);
        assertThat(deliveries(pay)).isEqualTo(1);
        assertThat(audits(pay, "payments.credit.refunded")).isEqualTo(1);
    }

    @Test
    void aRefundThatNobodyApprovedIsNotDelivered() throws SQLException {
        Pay pay = credit();
        CreditRefundView pending = ask(pay, "rq-1", "CASH", "300.00");

        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-1", pending.id()))
                .isInstanceOf(CreditRefundNotApprovedException.class);

        assertThat(refundsPosted(pay)).isZero();
        assertThat(refundOuts(pay)).isZero();
    }

    @Test
    void cashIsDeliveredFromTheOwnOpenSessionOfTheCashierOnly() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        long ledgerBefore = ledgerTransactions(pay);

        assertThatThrownBy(() -> deliverCash(pay.otherCashier(), "dl-1", approved.id()))
                .as("a cashier without an open session").isInstanceOf(CashSessionNotOpenException.class);

        assertThat(ledgerTransactions(pay)).isEqualTo(ledgerBefore);
        assertThat(refundOuts(pay)).isZero();
        assertThat(viewCreditRefunds().get(pay.accountant(), request(), approved.id()).status()).isEqualTo("APPROVED");
        openSession(pay.otherCashier(), "400.00");
        assertThat(deliverCash(pay.otherCashier(), "dl-2", approved.id()).delivery().deliveredBy())
                .isEqualTo(pay.otherCashier().accountId());
        assertThat(expectedCash(pay, pay.otherCashier())).isEqualByComparingTo("100.00");
    }

    @Test
    void theExpectedCashNeverEndsBelowZeroAndNothingIsWritten() throws SQLException {
        Pay pay = credit();
        openSession(pay.otherCashier(), "100.00");
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        long ledgerBefore = ledgerTransactions(pay);

        assertThatThrownBy(() -> deliverCash(pay.otherCashier(), "dl-1", approved.id()))
                .isInstanceOf(CashExpectedNegativeException.class);

        assertThat(ledgerTransactions(pay)).isEqualTo(ledgerBefore);
        assertThat(refundOuts(pay)).isZero();
        assertThat(deliveries(pay)).isZero();
        assertThat(viewCreditRefunds().get(pay.accountant(), request(), approved.id()).status()).isEqualTo("APPROVED");
    }

    @Test
    void theRouteMustMatchTheMethodTheRequestAskedFor() throws SQLException {
        Pay pay = credit();
        CreditRefundView cash = approved(pay, "CASH", "100.00");
        CreditRefundView transfer = approved(pay, "BANK_TRANSFER", "100.00");

        assertThatThrownBy(() -> deliverTransfer(pay.accountant(), "dl-1", cash.id()))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-2", transfer.id()))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> deliverCreditRefund().deliverTransfer(pay.accountant(), request(), "dl-3", transfer.id(),
                "BAC", "abc")).as("a reference shorter than four characters").isInstanceOf(InvalidPaymentsValueException.class);

        assertThat(refundsPosted(pay)).isZero();
        assertThat(deliveries(pay)).isZero();
    }

    @Test
    void anIncompletePaymentsMapRefusesTheDeliveryAndNothingIsWritten() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        ownerExec(pay, "update ledger_account set is_active = false where institution_id = ? and id = ?", pay.institution(),
                pay.bankAccount());

        assertThatThrownBy(() -> deliverCash(pay.cashier(), "dl-1", approved.id()))
                .isInstanceOf(PostingAccountsIncompleteException.class);

        assertThat(refundOuts(pay)).isZero();
        assertThat(refundsPosted(pay)).isZero();
    }

    // --- The guardian and the amount ---

    @Test
    void theGuardianMustHaveACurrentLinkWithTheStudentAtTheRequestAndAtTheApproval() throws SQLException {
        Pay pay = credit();
        UUID stranger = guardian(pay);

        assertThatThrownBy(() -> requestCreditRefund().request(pay.accountant(), request(), "rq-0", pay.student(0), stranger,
                "CASH", "10.00", WHY)).isInstanceOf(NotAGuardianOfStudentException.class);
        assertThatThrownBy(() -> requestCreditRefund().request(pay.accountant(), request(), "rq-x", pay.student(0),
                UUID.randomUUID(), "CASH", "10.00", WHY)).as("a guardian that does not exist")
                .isInstanceOf(NotAGuardianOfStudentException.class);
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "10.00");
        // Today's date in Honduras, the day the database checks against, whatever the time zone of the session.
        ownerExec(pay, "update guardians_guardian_student set valid_to = (now() at time zone 'America/Tegucigalpa')::date "
                + "where institution_id = ? and guardian_id = ?", pay.institution(), guardian);

        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(NotAGuardianOfStudentException.class);
        assertThat(decisions(pay)).isZero();
        assertThat(count(pay, "select count(*) from payments_credit_refund_request where institution_id = ?")).isEqualTo(1);
    }

    @Test
    void theAmountIsPositiveInHnlWithAtMostTwoDecimalsAndTheMethodIsKnown() throws SQLException {
        Pay pay = credit();

        for (String amount : List.of("0", "0.00", "-1.00", "1.005", "abc", "")) {
            assertThatThrownBy(() -> ask(pay, "rq-" + amount, "CASH", amount)).as(amount)
                    .isInstanceOf(InvalidPaymentsValueException.class);
        }
        assertThatThrownBy(() -> ask(pay, "rq-m", "CHEQUE", "10.00")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> requestCreditRefund().request(pay.accountant(), request(), "rq-r", pay.student(0), guardian,
                "CASH", "10.00", "corto")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> requestCreditRefund().request(pay.accountant(), request(), null, pay.student(0), guardian,
                "CASH", "10.00", WHY)).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThat(ask(pay, "rq-ok", "CASH", "0.01").amount()).isEqualTo(hnl("0.01"));
        assertThat(count(pay, "select count(*) from payments_credit_refund_request where institution_id = ?")).isEqualTo(1);
    }

    @Test
    void theCreditUsedBetweenTheRequestAndTheApprovalRefusesTheApproval() throws SQLException {
        Pay pay = credit();
        accrue(pay.env(), "mar", MARCH);
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");

        applyCredit().apply(pay.cashier(), request(), "k-apply", pay.student(0), "HNL");

        assertThat(available(pay, 0)).isZero();
        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", requested.id()))
                .isInstanceOf(RefundExceedsAvailableException.class);
        assertThat(decisions(pay)).isZero();
    }

    @Test
    void twoRefundsThatTogetherExceedTheCreditApproveOnlyWhatFits() throws SQLException {
        Pay pay = credit();
        CreditRefundView first = ask(pay, "rq-1", "CASH", "300.00");
        CreditRefundView second = ask(pay, "rq-2", "BANK_TRANSFER", "300.00");

        approve(pay.administrator(), "ap-1", first.id());

        assertThatThrownBy(() -> approve(pay.administrator(), "ap-2", second.id()))
                .isInstanceOf(RefundExceedsAvailableException.class);
        assertThat(decisions(pay)).isEqualTo(1);
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
    }

    // --- The credit of the other cuts sees the reservation ---

    @Test
    void theApplicationOfCreditAndTheTransferToASiblingSeeLessCreditWhileARefundHoldsIt() throws SQLException {
        Pay pay = credit();
        accrue(pay.env(), "mar", MARCH);
        // Before any refund the credit is the 500.00 of the payment: the cuts before this one behave as they did.
        assertThat(available(pay, 0)).isEqualByComparingTo("500.00");
        CreditRefundView approved = approved(pay, "CASH", "300.00");

        assertThat(available(pay, 0)).as("the cut that applies credit sees 200.00").isEqualByComparingTo("200.00");
        assertThatThrownBy(() -> requestCreditTransfer().request(pay.accountant(), request(), "tr-1", pay.student(0),
                pay.student(1), "300.00", "El saldo a favor paga la mensualidad del hermano"))
                .as("the cut that transfers credit sees 200.00").isInstanceOf(TransferExceedsAvailableException.class);
        assertThat(requestCreditTransfer().request(pay.accountant(), request(), "tr-2", pay.student(0), pay.student(1), "200.00",
                "El saldo a favor paga la mensualidad del hermano").status()).isEqualTo("PENDING");
        CreditApplicationView applied = applyCredit().apply(pay.cashier(), request(), "k-apply", pay.student(0), "HNL");
        assertThat(applied.amount()).as("only the 200.00 that nothing reserves is applied").isEqualTo(hnl("200.00"));

        cancel(pay.administrator(), "cn-1", approved.id());
        assertThat(available(pay, 0)).as("the cancelled reservation does not count").isEqualByComparingTo("300.00");
    }

    // --- Keys ---

    @Test
    void theSameKeyWithTheSameBodyAnswersTheSameRequestAndAnotherBodyIsRefused() throws SQLException {
        Pay pay = credit();
        CreditRefundView first = ask(pay, "rq-1", "CASH", "300.00");

        CreditRefundView replay = ask(pay, "rq-1", "CASH", "300.00");

        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(replay.requestedAt()).isEqualTo(first.requestedAt());
        assertThatThrownBy(() -> ask(pay, "rq-1", "CASH", "301.00")).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> ask(pay, "rq-1", "BANK_TRANSFER", "300.00")).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> requestCreditRefund().request(pay.cashier(), request(), "rq-1", pay.student(0), guardian, "CASH",
                "300.00", WHY)).as("another actor with the same key").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(count(pay, "select count(*) from payments_credit_refund_request where institution_id = ?")).isEqualTo(1);
        assertThat(audits(pay, "payments.credit.refund_requested")).isEqualTo(1);
    }

    @Test
    void theSameApprovalAndCancellationKeysAnswerOnceAndAnotherRequestIsRefused() throws SQLException {
        Pay pay = credit();
        CreditRefundView first = ask(pay, "rq-1", "CASH", "100.00");
        CreditRefundView second = ask(pay, "rq-2", "CASH", "100.00");

        CreditRefundView approved = approve(pay.administrator(), "ap-1", first.id());
        CreditRefundView replay = approve(pay.administrator(), "ap-1", first.id());

        assertThat(replay.decision().decidedAt()).isEqualTo(approved.decision().decidedAt());
        assertThat(replay.lines()).isEqualTo(approved.lines());
        assertThatThrownBy(() -> approve(pay.administrator(), "ap-1", second.id()))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        cancel(pay.administrator(), "cn-1", first.id());
        assertThat(cancel(pay.administrator(), "cn-1", first.id()).status()).as("the same cancellation again").isEqualTo("CANCELLED");
        assertThatThrownBy(() -> cancel(pay.administrator(), "cn-1", second.id()))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(decisions(pay)).isEqualTo(1);
        assertThat(audits(pay, "payments.credit.refund_approved")).isEqualTo(1);
        assertThat(audits(pay, "payments.credit.refund_cancelled")).isEqualTo(1);
    }

    // --- Concurrency ---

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
        Pay pay = credit();
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");
        AuthenticatedActor second = actorOf(pay.institution(), "administrator");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", requested.id()),
                () -> approve(second, "ap-b", requested.id())));

        assertThat(outcomes).filteredOn(outcome -> outcome instanceof CreditRefundView).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome instanceof Throwable).singleElement()
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThat(decisions(pay)).isEqualTo(1);
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
    }

    @Test
    void twoApprovalsOfDifferentRefundsAtTheSameTimeNeverReserveMoreThanTheCredit() throws Exception {
        Pay pay = credit();
        CreditRefundView a = ask(pay, "rq-1", "CASH", "300.00");
        CreditRefundView b = ask(pay, "rq-2", "BANK_TRANSFER", "300.00");
        AuthenticatedActor second = actorOf(pay.institution(), "administrator");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", a.id()),
                () -> approve(second, "ap-b", b.id())));

        assertThat(outcomes).filteredOn(outcome -> outcome instanceof CreditRefundView).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome instanceof Throwable).singleElement()
                .isInstanceOf(RefundExceedsAvailableException.class);
        assertThat(decimal(pay.institution(), "select coalesce(sum(amount), 0) from payments_credit_refund_line where "
                + "institution_id = ?", pay.institution())).isEqualByComparingTo("300.00");
        assertThat(available(pay, 0)).isEqualByComparingTo("200.00");
    }

    @Test
    void anApprovalAtTheSameTimeAsACreditApplicationNeverGivesMoreCreditThanThePaymentsHad() throws Exception {
        Pay pay = credit();
        accrue(pay.env(), "mar", MARCH);
        CreditRefundView requested = ask(pay, "rq-1", "CASH", "300.00");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-a", requested.id()),
                () -> applyCredit().apply(pay.cashier(), request(), "k-apply", pay.student(0), "HNL")));

        // Either order is right: the refund first leaves 200.00 for the application, the application first leaves nothing for the
        // refund, which is the refusal of the rule and not a failure.
        assertThat(outcomes.get(0)).as("the approval: %s", outcomes).satisfiesAnyOf(
                approved -> assertThat(approved).isInstanceOf(CreditRefundView.class),
                refused -> assertThat(refused).isInstanceOf(RefundExceedsAvailableException.class));
        assertThat(outcomes.get(1)).as("the application: %s", outcomes).satisfiesAnyOf(
                applied -> assertThat(applied).isInstanceOf(CreditApplicationView.class),
                refused -> assertThat(refused).isInstanceOf(NothingToApplyException.class));
        BigDecimal reserved = decimal(pay.institution(), "select coalesce(sum(amount), 0) from payments_credit_refund_line where "
                + "institution_id = ?", pay.institution());
        BigDecimal allocated = decimal(pay.institution(), "select coalesce(sum(amount), 0) from payments_payment_allocation where "
                + "institution_id = ?", pay.institution());
        assertThat(reserved.add(allocated)).as("allocations plus reservations never exceed what was paid")
                .isLessThanOrEqualTo(new BigDecimal("1380.00"));
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    @Test
    void anApprovalAtTheSameTimeAsTheApprovalOfATransferOfTheSameCreditNeverGivesItTwice() throws Exception {
        Pay pay = credit();
        CreditTransferView transfer = requestCreditTransfer().request(pay.accountant(), request(), "tr-1", pay.student(0),
                pay.student(1), "300.00", "El saldo a favor paga la mensualidad del hermano");
        CreditRefundView refund = ask(pay, "rq-1", "CASH", "300.00");
        AuthenticatedActor second = actorOf(pay.institution(), "administrator");

        List<Object> outcomes = race(List.of(() -> approve(pay.administrator(), "ap-r", refund.id()),
                () -> decideCreditTransfer().approve(second, request(), "ap-t", transfer.id())));

        assertThat(outcomes.get(0)).as("the refund: %s", outcomes).satisfiesAnyOf(
                approved -> assertThat(approved).isInstanceOf(CreditRefundView.class),
                refused -> assertThat(refused).isInstanceOf(RefundExceedsAvailableException.class));
        assertThat(outcomes.get(1)).as("the transfer: %s", outcomes).satisfiesAnyOf(
                approved -> assertThat(approved).isInstanceOf(CreditTransferView.class),
                refused -> assertThat(refused).isInstanceOf(TransferExceedsAvailableException.class));
        // 300.00 + 300.00 would be 600.00 of a 500.00 credit: exactly one of the two is approved.
        assertThat(outcomes).filteredOn(outcome -> outcome instanceof Throwable).hasSize(1);
        BigDecimal transferred = decimal(pay.institution(), "select coalesce(sum(a.amount), 0) from payments_payment_allocation a "
                + "where a.institution_id = ? and a.charge_id in (select id from charges_charge where institution_id = a.institution_id "
                + "and student_id = '" + pay.student(1) + "')", pay.institution());
        BigDecimal reserved = decimal(pay.institution(), "select coalesce(sum(amount), 0) from payments_credit_refund_line where "
                + "institution_id = ?", pay.institution());
        assertThat(transferred.add(reserved)).as("what left the credit of the student, in transfer or in reservation")
                .isEqualByComparingTo("300.00");
    }

    @Test
    void aDeliveryAndACancellationAtTheSameTimeLeaveExactlyOne() throws Exception {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");

        List<Object> outcomes = race(List.of(() -> deliverCash(pay.cashier(), "dl-1", approved.id()),
                () -> cancel(pay.administrator(), "cn-1", approved.id())));

        assertThat(outcomes).filteredOn(outcome -> outcome instanceof CreditRefundView).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome instanceof Throwable).singleElement()
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        String status = viewCreditRefunds().get(pay.accountant(), request(), approved.id()).status();
        assertThat(status).isIn("DELIVERED", "CANCELLED");
        assertThat(refundsPosted(pay)).isEqualTo(status.equals("DELIVERED") ? 1 : 0);
        assertThat(refundOuts(pay)).isEqualTo(status.equals("DELIVERED") ? 1 : 0);
        assertThat(available(pay, 0)).isEqualByComparingTo(status.equals("DELIVERED") ? "200.00" : "500.00");
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    @Test
    void aDeliveryAndTheCloseOfTheSessionAtTheSameTimeTakeTurns() throws Exception {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        UUID session = firstId(pay.institution(), "select id from cashbox_session where institution_id = ? and cashier_id = ? "
                + "and status = 'open'", pay.institution(), pay.cashier().accountId());
        SessionDetails details = new SessionDetails(new JooqCashMovementRepository(dsl), new JooqCashCloseRepository(dsl),
                new JooqCashApprovalRepository(dsl));
        CloseSession close = new CloseSession(transactionRunner(), new JooqCashSessionRepository(dsl),
                new JooqCashMovementRepository(dsl), new JooqCashCloseRepository(dsl), details, new JooqAuditLogWriter(dsl), NOW);

        List<Object> outcomes = race(List.of(() -> deliverCash(pay.cashier(), "dl-1", approved.id()),
                () -> close.close(pay.cashier(), request(), "close-1", session, "1000.00",
                        "Cierre con diferencia por entrega de reembolso")));

        // Either the delivery came first (its refund_out is in the session the close counts) or the close came first (the cashier
        // has no open session any more, which is the refusal of the rule and not a failure).
        assertThat(outcomes.get(0)).as("the delivery: %s", outcomes).satisfiesAnyOf(
                delivered -> assertThat(delivered).isInstanceOf(CreditRefundView.class),
                refused -> assertThat(refused).isInstanceOf(CashSessionNotOpenException.class));
        assertThat(outcomes.get(1)).as("the close: %s", outcomes).isNotInstanceOf(Throwable.class);
        boolean delivered = outcomes.get(0) instanceof CreditRefundView;
        assertThat(refundOuts(pay)).isEqualTo(delivered ? 1 : 0);
        assertThat(refundsPosted(pay)).isEqualTo(delivered ? 1 : 0);
        assertThat(decimal(pay.institution(), "select c.expected_amount - (s.opening_float + coalesce(sum(case when m.type in "
                + "('withdrawal', 'payment_out', 'refund_out') then -m.amount else m.amount end), 0)) from cashbox_session_close c "
                + "join cashbox_session s on s.institution_id = c.institution_id and s.id = c.session_id left join cashbox_movement m "
                + "on m.institution_id = s.institution_id and m.session_id = s.id where c.institution_id = ? and s.id = '" + session
                + "' group by c.expected_amount, s.opening_float", pay.institution()))
                .as("the close counted exactly the movements of the session").isEqualByComparingTo("0");
    }

    // --- Isolation between institutions ---

    @Test
    void anotherInstitutionNeitherSeesNorDecidesNorDeliversTheRequest() throws SQLException {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");
        Pay other = seedPayments(1, "800.00", "10");

        assertThatThrownBy(() -> viewCreditRefunds().get(other.administrator(), request(), approved.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> approve(other.administrator(), "ap-x", approved.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> decideCreditRefund().reject(other.administrator(), request(), "rj-x", approved.id(), NO))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> cancel(other.administrator(), "cn-x", approved.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> deliverCash(other.cashier(), "dl-x", approved.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requestCreditRefund().request(other.accountant(), request(), "rq-x", pay.student(0), guardian,
                "CASH", "10.00", WHY)).as("a student of another institution").isInstanceOf(ResourceNotFoundException.class);
        assertThat(viewCreditRefunds().list(other.administrator(), request(), new RefundFilter(null, null),
                new PageRequest(0, 50, "requestedAt", false)).total()).isZero();
        for (String table : List.of("payments_credit_refund_request", "payments_credit_refund_decision",
                "payments_credit_refund_line")) {
            assertThat(countVisibleAsApplication(other.institution(), table)).as(table).isZero();
            assertThat(countVisibleAsApplication(pay.institution(), table)).as(table).isPositive();
        }
    }

    @Test
    void thePortalHasNoGrantsOnTheRefundTables() throws SQLException {
        Pay pay = credit();
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution()); var st = c.createStatement()) {
            var rs = st.executeQuery("select count(*) from information_schema.role_table_grants where grantee = 'confia_portal_app' "
                    + "and table_name like 'payments_credit_refund%'");
            rs.next();
            assertThat(rs.getLong(1)).isZero();
            c.rollback();
        }
    }

    // --- The list ---

    @Test
    void theListNarrowsByDerivedStatusAndStudent() throws SQLException {
        Pay pay = credit();
        ask(pay, "rq-1", "CASH", "10.00");
        CreditRefundView rejected = ask(pay, "rq-2", "CASH", "10.00");
        decideCreditRefund().reject(pay.administrator(), request(), "rj-1", rejected.id(), NO);
        CreditRefundView cancelled = approved(pay, "CASH", "10.00");
        cancel(pay.administrator(), "cn-1", cancelled.id());
        CreditRefundView delivered = approved(pay, "CASH", "10.00");
        deliverCash(pay.cashier(), "dl-1", delivered.id());
        approved(pay, "BANK_TRANSFER", "10.00");
        PageRequest page = new PageRequest(0, 50, "requestedAt", false);

        for (String status : List.of("PENDING", "REJECTED", "CANCELLED", "DELIVERED", "APPROVED")) {
            Page<CreditRefundView> found = viewCreditRefunds().list(pay.accountant(), request(), new RefundFilter(status, null),
                    page);
            assertThat(found.items()).as(status).hasSize(1);
            assertThat(found.items().get(0).status()).isEqualTo(status);
        }
        assertThat(viewCreditRefunds().list(pay.accountant(), request(), new RefundFilter("EXPIRED", null), page).total()).isZero();
        assertThat(viewCreditRefunds().list(pay.accountant(), request(), new RefundFilter(null, pay.student(0)), page).total())
                .isEqualTo(5);
        assertThat(viewCreditRefunds().list(pay.accountant(), request(), new RefundFilter(null, pay.student(1)), page).total())
                .isZero();
        assertThatThrownBy(() -> new RefundFilter("DONE", null)).isInstanceOf(InvalidPaymentsValueException.class);
    }

    // --- The reversal afterwards ---

    @Test
    void aPaymentWhoseCreditIsReservedOrPaidOutIsNotReversedWhetherRequestedBeforeOrAfter() throws SQLException {
        Pay pay = credit();
        UUID payment = firstPayment(pay);
        PaymentReversalView early = requestReversal().request(pay.accountant(), request(), "rv-early", payment,
                "Cobro duplicado del mismo recibo de caja");
        CreditRefundView approved = approved(pay, "CASH", "300.00");

        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), "rv-late", payment,
                "Cobro duplicado del mismo recibo de caja")).as("a new request").isInstanceOf(CreditRefundedException.class);
        assertThatThrownBy(() -> decideReversal().approve(pay.administrator(), request(), "rv-ap", early.id()))
                .as("the approval of a request made before").isInstanceOf(CreditRefundedException.class);
        assertThat(getPayment().get(pay.accountant(), request(), payment).status()).isEqualTo("confirmed");
        assertThatThrownBy(() -> ownerExec(pay, "update payments_payment set status = 'reversed' where institution_id = ? and id = ?",
                pay.institution(), payment)).as("and the database refuses it too").isInstanceOf(SQLException.class);

        deliverCash(pay.cashier(), "dl-1", approved.id());
        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), "rv-after", payment,
                "Cobro duplicado del mismo recibo de caja")).as("after the delivery").isInstanceOf(CreditRefundedException.class);
    }

    @Test
    void aPaymentWhoseRefundWasCancelledOrNeverApprovedStillReversesAsBefore() throws SQLException {
        Pay pay = credit();
        UUID payment = firstPayment(pay);
        ask(pay, "rq-pending", "CASH", "100.00");
        CreditRefundView cancelled = approved(pay, "CASH", "300.00");
        cancel(pay.administrator(), "cn-1", cancelled.id());
        UUID requested = requestReversal().request(pay.accountant(), request(), "rv-1", payment,
                "Cobro duplicado del mismo recibo de caja").id();

        PaymentReversalView done = decideReversal().approve(pay.administrator(), request(), "rv-ap", requested);

        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(getPayment().get(pay.accountant(), request(), payment).status()).isEqualTo("reversed");
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }

    // --- The rules the database repeats ---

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

    private UUID rawRequest(Connection c, Pay pay, UUID requester, String amount, String method) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "select set_config('app.actor_id', ?, true)", requester.toString());
        exec(c, "insert into payments_credit_refund_request (institution_id, id, student_id, guardian_id, method, currency, amount, "
                + "reason, requested_by, request_key, request_hash) values (?, ?, ?, ?, ?, 'HNL', " + amount + ", ?, ?, ?, ?)",
                pay.institution(), id, pay.student(0), guardian, method, WHY, requester, "raw-" + id, HASH);
        return id;
    }

    private UUID rawApproval(Connection c, Pay pay, UUID request, UUID approver) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "select set_config('app.actor_id', ?, true)", approver.toString());
        exec(c, "insert into payments_credit_refund_decision (institution_id, id, request_id, decision, decided_by, request_key, "
                + "request_hash) values (?, ?, ?, 'APPROVED', ?, ?, ?)", pay.institution(), id, request, approver, "raw-" + id, HASH);
        return id;
    }

    private void rawLine(Connection c, Pay pay, UUID decision, UUID payment, String amount, int position) throws SQLException {
        exec(c, "insert into payments_credit_refund_line (institution_id, decision_id, payment_id, currency, amount, position) "
                + "values (?, ?, ?, 'HNL', " + amount + ", ?)", pay.institution(), decision, payment, position);
    }

    @Test
    void theDatabaseRefusesToEditOrDeleteAnyRecordOfARefundAndATruncate() throws SQLException {
        Pay pay = credit();
        deliverCash(pay.cashier(), "dl-1", approved(pay, "CASH", "100.00").id());
        cancel(pay.administrator(), "cn-1", approved(pay, "CASH", "100.00").id());

        for (String table : List.of("request", "decision", "line", "cancellation", "delivery")) {
            String full = "payments_credit_refund_" + table;
            assertThatThrownBy(() -> ownerExec(pay, "update " + full + " set institution_id = institution_id where institution_id = ?",
                    pay.institution())).as("update " + table).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> ownerExec(pay, "delete from " + full + " where institution_id = ?", pay.institution()))
                    .as("delete " + table).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> ownerExec(pay, "truncate " + full)).as("truncate " + table).isInstanceOf(SQLException.class);
            assertThat(count(pay, "select count(*) from " + full + " where institution_id = ?")).as(table).isPositive();
        }
    }

    @Test
    void theDatabaseRefusesARequestNotWrittenByItsAuthorAndADecisionByTheRequesterOrOutOfTime() throws SQLException {
        Pay pay = credit();
        String insert = "insert into payments_credit_refund_request (institution_id, id, student_id, guardian_id, method, currency, "
                + "amount, reason, requested_by, request_key, request_hash) values (?, ?, ?, ?, 'CASH', 'HNL', 10, ?, ?, ?, ?)";
        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pay.student(0), guardian, WHY, pay.accountant().accountId(), "raw-1", HASH))
                .as("written by another account").isInstanceOf(SQLException.class)
                .hasMessageContaining("a request is written by its author");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pay.student(0), guardian, "corto", pay.accountant().accountId(), "raw-2", HASH))
                .as("a reason that is too short").isInstanceOf(SQLException.class);

        CreditRefundView requested = ask(pay, "rq-1", "CASH", "10.00");
        String reject = "insert into payments_credit_refund_decision (institution_id, id, request_id, decision, reason, decided_by, "
                + "decided_at, request_key, request_hash) values (?, ?, ?, 'REJECTED', ?, ?, ?, ?, ?)";
        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), reject, pay.institution(), UUID.randomUUID(),
                requested.id(), NO, pay.accountant().accountId(), java.sql.Timestamp.from(Instant.now()), "raw-3", HASH))
                .as("the one who requested it").isInstanceOf(SQLException.class)
                .hasMessageContaining("the one who requests a refund never approves or rejects it");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), reject, pay.institution(), UUID.randomUUID(),
                requested.id(), NO, pay.administrator().accountId(),
                java.sql.Timestamp.from(requested.requestedAt().plus(Duration.ofHours(73))), "raw-4", HASH))
                .as("more than 72 hours later").isInstanceOf(SQLException.class)
                .hasMessageContaining("a request is decided within 72 hours of its request");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), reject, pay.institution(), UUID.randomUUID(),
                requested.id(), NO, pay.cashier().accountId(), java.sql.Timestamp.from(Instant.now()), "raw-5", HASH))
                .as("written by another account").isInstanceOf(SQLException.class)
                .hasMessageContaining("a decision is written by its author");
        assertThat(decisions(pay)).isZero();
    }

    @Test
    void theDatabaseAcceptsACompleteApprovalWrittenDirectlyAndRefusesLinesBeyondThePayment() throws SQLException {
        Pay pay = credit();
        UUID payment = firstPayment(pay);

        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            UUID request = rawRequest(c, pay, pay.accountant().accountId(), "500.00", "CASH");
            UUID decision = rawApproval(c, pay, request, pay.administrator().accountId());
            rawLine(c, pay, decision, payment, "500.00", 1);
            c.commit();
        }
        assertThat(available(pay, 0)).isZero();

        Pay another = credit();
        UUID anotherPayment = firstPayment(another);
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(another.institution())) {
                UUID request = rawRequest(c, another, another.accountant().accountId(), "500.01", "CASH");
                UUID decision = rawApproval(c, another, request, another.administrator().accountId());
                rawLine(c, another, decision, anotherPayment, "500.01", 1);
                c.commit();
            }
        }).as("a line that together with the allocations exceeds the payment").isInstanceOf(SQLException.class)
                .hasMessageContaining("the allocations and the refunds of a payment never exceed its amount");
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(another.institution())) {
                UUID request = rawRequest(c, another, another.accountant().accountId(), "300.00", "CASH");
                UUID decision = rawApproval(c, another, request, another.administrator().accountId());
                rawLine(c, another, decision, anotherPayment, "200.00", 1);
                c.commit();
            }
        }).as("an approval whose lines do not sum to its amount").isInstanceOf(SQLException.class)
                .hasMessageContaining("an approved refund is the sum of the lines that reserve it");
    }

    @Test
    void theDatabaseChecksTheSumAgainForALineAddedAfterTheCheckWasRunEarly() throws SQLException {
        Pay pay = credit();
        UUID first = firstPayment(pay);
        UUID second = cashPayment(pay, 0, "100.00").id();
        long decisionsBefore = decisions(pay);
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                UUID request = rawRequest(c, pay, pay.accountant().accountId(), "300.00", "CASH");
                UUID decision = rawApproval(c, pay, request, pay.administrator().accountId());
                rawLine(c, pay, decision, first, "300.00", 1);
                exec(c, "set constraints payments_credit_refund_is_whole_trg immediate");
                rawLine(c, pay, decision, second, "100.00", 2);
                c.commit();
            }
        }).isInstanceOf(SQLException.class).hasMessageContaining("an approved refund is the sum of the lines that reserve it");
        assertThat(decisions(pay)).isEqualTo(decisionsBefore);
    }

    @Test
    void theDatabaseRefusesALineOfAnotherStudentOrAddedToADecisionOfAnEarlierTransaction() throws SQLException {
        Pay pay = credit();
        PaymentDetail otherStudentPayment = cashPayment(pay, 1, "900.00");
        UUID mine = firstPayment(pay);
        CreditRefundView approved = approved(pay, "CASH", "100.00");
        UUID decision = firstId(pay.institution(), "select id from payments_credit_refund_decision where institution_id = ? and "
                + "request_id = ?", pay.institution(), approved.id());

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                UUID request = rawRequest(c, pay, pay.accountant().accountId(), "10.00", "CASH");
                UUID raw = rawApproval(c, pay, request, pay.administrator().accountId());
                rawLine(c, pay, raw, otherStudentPayment.id(), "10.00", 1);
                c.commit();
            }
        }).as("a payment of another student").isInstanceOf(SQLException.class)
                .hasMessageContaining("a refund takes only from the confirmed payments of the student");
        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                exec(c, "select set_config('app.actor_id', ?, true)", pay.administrator().accountId().toString());
                rawLine(c, pay, decision, mine, "1.00", 2);
                c.commit();
            }
        }).as("a line added to a decision of an earlier transaction").isInstanceOf(SQLException.class)
                .hasMessageContaining("a line is added only in the transaction of its approval");
    }

    @Test
    void theDatabaseRefusesAnAllocationThatTogetherWithTheReservationExceedsThePayment() throws SQLException {
        Pay pay = credit();
        accrue(pay.env(), "mar", MARCH);
        approved(pay, "CASH", "300.00");
        UUID payment = firstPayment(pay);
        UUID march = marchChargeOf(pay, 0);
        String allocate = "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) "
                + "values (?, ?, ?, ?, ?::numeric, 'HNL')";

        assertThatThrownBy(() -> ownerExec(pay, allocate, pay.institution(), UUID.randomUUID(), payment, march, "200.01"))
                .as("1,380.00 paid, 880.00 allocated, 300.00 reserved: 200.00 is left").isInstanceOf(SQLException.class)
                .hasMessageContaining("the allocations of a payment never exceed its amount");
        ownerExec(pay, allocate, pay.institution(), UUID.randomUUID(), payment, march, "200.00");
        assertThat(available(pay, 0)).isZero();
    }

    @Test
    void theDatabaseRefusesARefundOfTheLedgerThatNoDeliveryNames() throws SQLException {
        Pay pay = credit();
        UUID transaction = UUID.randomUUID();
        UUID account = firstId(pay.institution(), "select s.id from ledger_student_account s where s.institution_id = ? "
                + "and s.student_id = ?", pay.institution(), pay.student(0));

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                exec(c, "insert into ledger_transaction (institution_id, id, kind, effective_on, source_module, idempotency_key, "
                        + "payload_hash, created_by, reason) values (?, ?, 'REFUND', current_date, 'payments', ?, ?, ?, ?)",
                        pay.institution(), transaction, "raw:" + transaction, HASH, pay.cashier().accountId(),
                        "Credit refunded: see payments_credit_refund");
                exec(c, "insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, "
                        + "side, amount, currency) values (?, ?, ?, 1, ?, ?, 'DEBIT', 10, 'HNL')", pay.institution(),
                        UUID.randomUUID(), transaction, pay.env().receivable(), account);
                exec(c, "insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, side, amount, "
                        + "currency) values (?, ?, ?, 2, ?, 'CREDIT', 10, 'HNL')", pay.institution(), UUID.randomUUID(),
                        transaction, pay.cashAccount());
                c.commit();
            }
        }).as("no credit leaves without a delivery").isInstanceOf(SQLException.class)
                .hasMessageContaining("a refund of the ledger is the result of a delivery of an approved request");
        assertThat(refundsPosted(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesARefundOutMovementThatNoDeliveryNames() throws SQLException {
        Pay pay = credit();
        UUID session = firstId(pay.institution(), "select id from cashbox_session where institution_id = ? and cashier_id = ? "
                + "and status = 'open'", pay.institution(), pay.cashier().accountId());
        String insert = "insert into cashbox_movement (institution_id, id, session_id, type, amount, currency, request_key, "
                + "request_hash, created_by) values (?, ?, ?, 'refund_out', 10, 'HNL', ?, ?, ?)";

        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), insert, pay.institution(), UUID.randomUUID(), session,
                "raw-out", HASH, pay.cashier().accountId()))
                .as("cash never leaves a session without a delivery").isInstanceOf(SQLException.class)
                .hasMessageContaining("a refund_out movement is claimed by the delivery of a refund");
        assertThat(refundOuts(pay)).isZero();
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), insert, pay.institution(), UUID.randomUUID(),
                session, "raw-out-2", HASH, pay.administrator().accountId()))
                .as("only the cashier of the session writes it").isInstanceOf(SQLException.class)
                .hasMessageContaining("a movement is written by the cashier of its session");
    }

    @Test
    void theDatabaseRefusesTheDeliveryOfARefundThatWasNotApprovedOrWasCancelled() throws SQLException {
        Pay pay = credit();
        CreditRefundView pending = ask(pay, "rq-1", "BANK_TRANSFER", "10.00");
        CreditRefundView cancelled = approved(pay, "BANK_TRANSFER", "10.00");
        cancel(pay.administrator(), "cn-1", cancelled.id());
        String insert = "insert into payments_credit_refund_delivery (institution_id, id, request_id, ledger_transaction_id, "
                + "bank_name, bank_reference, delivered_by, request_key, request_hash) values (?, ?, ?, ?, 'BAC', 'TRF-0001', ?, ?, ?)";

        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pending.id(), UUID.randomUUID(), pay.accountant().accountId(), "raw-1", HASH)).isInstanceOf(SQLException.class)
                .hasMessageContaining("only an approved refund is delivered");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), insert, pay.institution(), UUID.randomUUID(),
                cancelled.id(), UUID.randomUUID(), pay.accountant().accountId(), "raw-2", HASH)).isInstanceOf(SQLException.class)
                .hasMessageContaining("a cancelled refund is not delivered");
        assertThat(deliveries(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesTheCancellationOfARefundThatWasNotApprovedOrWasDelivered() throws SQLException {
        Pay pay = credit();
        CreditRefundView pending = ask(pay, "rq-1", "CASH", "10.00");
        CreditRefundView delivered = approved(pay, "CASH", "10.00");
        deliverCash(pay.cashier(), "dl-1", delivered.id());
        String insert = "insert into payments_credit_refund_cancellation (institution_id, id, request_id, reason, cancelled_by, "
                + "request_key, request_hash) values (?, ?, ?, ?, ?, ?, ?)";

        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), insert, pay.institution(), UUID.randomUUID(),
                pending.id(), NO, pay.administrator().accountId(), "raw-1", HASH)).isInstanceOf(SQLException.class)
                .hasMessageContaining("only an approved refund is cancelled");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(), insert, pay.institution(), UUID.randomUUID(),
                delivered.id(), NO, pay.administrator().accountId(), "raw-2", HASH)).isInstanceOf(SQLException.class)
                .hasMessageContaining("a refund that was delivered is not cancelled");
    }
}
