package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.cashbox.application.CloseSession;
import com.confia.cashbox.application.SessionDetails;
import com.confia.cashbox.infrastructure.JooqCashApprovalRepository;
import com.confia.cashbox.infrastructure.JooqCashCloseRepository;
import com.confia.cashbox.infrastructure.JooqCashMovementRepository;
import com.confia.cashbox.infrastructure.JooqCashSessionRepository;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.domain.ApprovalExpiredException;
import com.confia.payments.domain.CashSessionNotOpenException;
import com.confia.payments.domain.IdempotencyKeyRequiredException;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.PaymentNotReversibleException;
import com.confia.payments.domain.PaymentReversalAlreadyDecidedException;
import com.confia.payments.domain.PaymentReversalPendingException;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.SelfApprovalForbiddenException;
import com.confia.payments.infrastructure.JooqPaymentAllocationRepository;
import com.confia.payments.infrastructure.JooqPaymentRepository;
import com.confia.payments.infrastructure.JooqPaymentReversalRepository;
import com.confia.shared.infrastructure.JooqAuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.students.infrastructure.JooqStudentDirectory;
import com.confia.support.StaffRoleFixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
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
 * The reversal of a confirmed payment against a real PostgreSQL (docs/cortes/payments-reversal.md): the request touches nothing; the
 * approval by ANOTHER person posts the REVERSAL, takes the cash back out of the session where it was collected (while it is open)
 * and moves the payment to reversed, all in one transaction; the charges the payment covered are open again, can be paid again and
 * voided; the keys, the 72 hours, the double approval, the approval that races the close of the session, the audit trail and the
 * rules the database repeats in triggers. Accounts, prices and people are fictional.
 */
class ReversePaymentIT extends PaymentsFixture {

    private static final String WHY = "Cobro duplicado del mismo recibo de caja";
    private static final String NO = "No existe evidencia del cobro duplicado";
    private static final String ONE = "a".repeat(64);

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private Pay payerWithTwoCharges() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        accrue(pay.env(), "mar", MARCH);
        return pay;
    }

    private AuthenticatedActor secondAdministrator(Pay pay) throws SQLException {
        return actorOf(pay.institution(), "administrator");
    }

    private PaymentDetail cashPayment(Pay pay, String amount) {
        return registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(0), amount));
    }

    private PaymentDetail confirmedTransfer(Pay pay, String amount, String reference) {
        PaymentDetail declared = registerPayment().register(pay.cashier(), request(), "declare-" + UUID.randomUUID(),
                transfer(pay.student(0), amount, reference));
        return confirmPayment().confirm(pay.administrator(), request(), "confirm-" + UUID.randomUUID(), declared.id());
    }

    private PaymentReversalView requestAs(AuthenticatedActor actor, UUID payment, String key) {
        return requestReversal().request(actor, request(), key, payment, WHY);
    }

    private String status(Pay pay, UUID payment) {
        return getPayment().get(pay.accountant(), request(), payment).status();
    }

    private BigDecimal expectedCash(Pay pay) throws SQLException {
        return decimal(pay.institution(), "select s.opening_float + coalesce(sum(case m.type when 'deposit' then m.amount "
                + "when 'withdrawal' then -m.amount when 'payment_out' then -m.amount else m.amount end), 0) from "
                + "cashbox_session s left join cashbox_movement m on m.institution_id = s.institution_id and m.session_id = "
                + "s.id where s.institution_id = ? and s.cashier_id = ? group by s.id, s.opening_float", pay.institution(),
                pay.cashier().accountId());
    }

    private long count(Pay pay, String sql, Object... parameters) throws SQLException {
        Object[] all = new Object[parameters.length + 1];
        all[0] = pay.institution();
        System.arraycopy(parameters, 0, all, 1, parameters.length);
        return scalar(pay.institution(), sql, all);
    }

    private long reversals(Pay pay) throws SQLException {
        return count(pay, "select count(*) from ledger_transaction where institution_id = ? and kind = 'REVERSAL'");
    }

    private long paymentOuts(Pay pay) throws SQLException {
        return count(pay, "select count(*) from cashbox_movement where institution_id = ? and type = 'payment_out'");
    }

    private long audits(Pay pay, String action) throws SQLException {
        return count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = ?", action);
    }

    private List<UUID> chargeIds(Pay pay) throws SQLException {
        List<UUID> ids = new ArrayList<>();
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution());
                var s = c.prepareStatement("select id from charges_charge where institution_id = ? and student_id = ? "
                        + "order by period_start")) {
            s.setObject(1, pay.institution());
            s.setObject(2, pay.student(0));
            try (var rs = s.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getObject(1, UUID.class));
                }
            }
        }
        return ids;
    }

    private UUID openSessionOf(Pay pay) throws SQLException {
        return firstId(pay.institution(), "select id from cashbox_session where institution_id = ? and cashier_id = ? "
                + "and status = 'open'", pay.institution(), pay.cashier().accountId());
    }

    private void closeSession(Pay pay, String declared) throws SQLException {
        UUID session = openSessionOf(pay);
        SessionDetails details = new SessionDetails(new JooqCashMovementRepository(dsl), new JooqCashCloseRepository(dsl),
                new JooqCashApprovalRepository(dsl));
        new CloseSession(transactionRunner(), new JooqCashSessionRepository(dsl), new JooqCashMovementRepository(dsl),
                new JooqCashCloseRepository(dsl), details, new JooqAuditLogWriter(dsl), NOW)
                .close(pay.cashier(), request(), "close-" + UUID.randomUUID(), session, declared, null);
    }

    // --- The acceptance criterion of the cut ---

    @Test
    void aCashPaymentOnTwoChargesIsReversedByAnotherAdministratorAndEverythingIsBackAsItWas() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "2000.00");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("1300.00");
        assertThat(expectedCash(pay)).isEqualByComparingTo("2500.00");
        long ledgerBefore = count(pay, "select count(*) from ledger_transaction where institution_id = ?");

        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");

        assertThat(requested.status()).isEqualTo("PENDING");
        assertThat(requested.amount()).isEqualTo(hnl("2000.00"));
        assertThat(requested.requestedBy()).isEqualTo(pay.accountant().accountId());
        assertThat(requested.decision()).isNull();
        assertThat(status(pay, payment.id())).as("a pending request changes nothing").isEqualTo("confirmed");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("1300.00");
        assertThat(expectedCash(pay)).isEqualByComparingTo("2500.00");
        assertThat(count(pay, "select count(*) from ledger_transaction where institution_id = ?")).isEqualTo(ledgerBefore);
        assertThat(getPayment().get(pay.accountant(), request(), payment.id()).reversal().status()).isEqualTo("PENDING");

        assertThatThrownBy(() -> decideReversal().approve(pay.accountant(), request(), "ap-self", requested.id()))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThat(status(pay, payment.id())).isEqualTo("confirmed");

        PaymentReversalView approved = decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id());

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decision().decidedBy()).isEqualTo(pay.administrator().accountId());
        assertThat(approved.decision().ledgerTransactionId()).isNotNull();
        assertThat(approved.decision().cashMovementId()).isNotNull();
        PaymentDetail after = getPayment().get(pay.accountant(), request(), payment.id());
        assertThat(after.status()).isEqualTo("reversed");
        assertThat(after.reversal().status()).isEqualTo("APPROVED");
        assertThat(after.allocated().isZero()).as("what a reversed payment applied no longer counts").isTrue();
        assertThat(owed(pay, pay.student(0))).as("both charges are as before").isEqualByComparingTo("3300.00");
        assertThat(expectedCash(pay)).as("the expected cash fell by the payment").isEqualByComparingTo("500.00");
        assertThat(count(pay, "select count(*) from cashbox_movement where institution_id = ? and type = 'payment_out' and "
                + "amount = 2000 and created_by = ?", pay.administrator().accountId())).isEqualTo(1);
        assertThat(reversals(pay)).isEqualTo(1);
        assertThat(decimal(pay.institution(), "select sum(e.amount) from ledger_entry e join ledger_transaction t on "
                + "t.institution_id = e.institution_id and t.id = e.transaction_id where e.institution_id = ? and t.kind = "
                + "'REVERSAL' and e.side = 'CREDIT' and e.account_id = ?", pay.institution(), pay.cashAccount()))
                .isEqualByComparingTo("2000.00");
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        assertThat(count(pay, "select count(*) from ledger_transaction where institution_id = ? and kind = 'REVERSAL' and "
                + "reason = 'Payment reversed: see payments_payment_reversal'")).as("the ledger keeps a fixed sentence")
                .isEqualTo(1);
        // The audit trail has both actors and never the text of the reason, only its hash.
        assertThat(audits(pay, "payments.payment.reversal_requested")).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'payments.payment.reversed' and actor_id = ? and approver_id = ? and reason = ?",
                pay.administrator().accountId(), pay.administrator().accountId(), PaymentsAudit.sha256Hex(WHY))).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and (before_value::text like ? "
                + "or after_value::text like ?)", "%duplicado%", "%duplicado%")).isZero();
        assertThat(viewReversals().get(pay.accountant(), request(), requested.id()).status()).isEqualTo("APPROVED");
    }

    @Test
    void theLedgerKeepsThePaymentAndItsReversalAndAReversedPaymentCannotBeReversedAgain() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "100.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");
        decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id());

        assertThat(count(pay, "select count(*) from ledger_transaction where institution_id = ? and source_module = 'payments' "
                + "and source_ref_id = ? and kind in ('PAYMENT', 'REVERSAL')", payment.id())).isEqualTo(2);
        assertThatThrownBy(() -> requestAs(pay.accountant(), payment.id(), "rq-2"))
                .isInstanceOf(PaymentNotReversibleException.class);
        assertThat(reversals(pay)).isEqualTo(1);
    }

    // --- Cash only while the session is open ---

    @Test
    void withTheSessionAlreadyClosedTheRequestIsRefusedAndNothingIsWritten() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "2000.00");
        closeSession(pay, "2500.00");

        assertThatThrownBy(() -> requestAs(pay.accountant(), payment.id(), "rq-1"))
                .isInstanceOf(CashSessionNotOpenException.class);

        assertThat(count(pay, "select count(*) from payments_payment_reversal_request where institution_id = ?")).isZero();
        assertThat(audits(pay, "payments.payment.reversal_requested")).isZero();
        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
    }

    @Test
    void aSessionClosedBetweenTheRequestAndTheApprovalRefusesTheApprovalAndNothingChanges() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "2000.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");
        closeSession(pay, "2500.00");
        long ledgerBefore = count(pay, "select count(*) from ledger_transaction where institution_id = ?");

        assertThatThrownBy(() -> decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id()))
                .isInstanceOf(CashSessionNotOpenException.class);

        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
        assertThat(count(pay, "select count(*) from ledger_transaction where institution_id = ?")).isEqualTo(ledgerBefore);
        assertThat(paymentOuts(pay)).isZero();
        assertThat(count(pay, "select count(*) from payments_payment_reversal_decision where institution_id = ?")).isZero();
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("1300.00");
    }

    @Test
    void theCashThatWasWithdrawnAlreadyCannotBeTakenOutAgainBecauseTheExpectedCashNeverGoesBelowZero() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        PaymentDetail payment = cashPayment(pay, "1650.00");
        ownerExecWithdrawal(pay, openSessionOf(pay), pay.cashier().accountId(), "2000.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");

        assertThatThrownBy(() -> decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id()))
                .isInstanceOf(com.confia.cashbox.domain.CashExpectedNegativeException.class);

        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
        assertThat(reversals(pay)).isZero();
    }

    @Test
    void aConfirmedTransferIsReversedWithNoMovementOfCashAndTheBankIsCredited() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = confirmedTransfer(pay, "2000.00", "BAC-000111");
        BigDecimal cashBefore = expectedCash(pay);
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");
        closeSession(pay, cashBefore.toPlainString());

        PaymentReversalView approved = decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id());

        assertThat(approved.decision().cashMovementId()).isNull();
        assertThat(status(pay, payment.id())).as("a transfer needs no open session").isEqualTo("reversed");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("3300.00");
        assertThat(paymentOuts(pay)).isZero();
        assertThat(decimal(pay.institution(), "select sum(e.amount) from ledger_entry e join ledger_transaction t on "
                + "t.institution_id = e.institution_id and t.id = e.transaction_id where e.institution_id = ? and t.kind = "
                + "'REVERSAL' and e.side = 'CREDIT' and e.account_id = ?", pay.institution(), pay.bankAccount()))
                .isEqualByComparingTo("2000.00");
    }

    // --- Who and what can be reversed ---

    @Test
    void aDeclaredOrRejectedTransferIsNotReversible() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail declared = registerPayment().register(pay.cashier(), request(), "declare-1",
                transfer(pay.student(0), "100.00", "BAC-000111"));
        PaymentDetail toReject = registerPayment().register(pay.cashier(), request(), "declare-2",
                transfer(pay.student(0), "100.00", "BAC-000222"));
        rejectPayment().reject(pay.administrator(), request(), "reject-2", toReject.id(), NO_REASON);

        assertThatThrownBy(() -> requestAs(pay.accountant(), declared.id(), "rq-1"))
                .isInstanceOf(PaymentNotReversibleException.class);
        assertThatThrownBy(() -> requestAs(pay.accountant(), toReject.id(), "rq-2"))
                .isInstanceOf(PaymentNotReversibleException.class);
    }

    @Test
    void aPaymentOfAnotherInstitutionOrThatDoesNotExistIsNotFound() throws SQLException {
        Pay pay = payerWithTwoCharges();
        Pay other = seedPayments(1);
        PaymentDetail mine = cashPayment(pay, "10.00");

        assertThatThrownBy(() -> requestAs(other.accountant(), mine.id(), "rq-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requestAs(pay.accountant(), UUID.randomUUID(), "rq-2"))
                .isInstanceOf(ResourceNotFoundException.class);
        PaymentReversalView requested = requestAs(pay.accountant(), mine.id(), "rq-3");
        assertThatThrownBy(() -> decideReversal().approve(other.administrator(), request(), "ap-1", requested.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewReversals().get(other.accountant(), request(), requested.id()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void theReasonIsFromTwentyToFiveHundredCharactersAndTheKeyIsRequired() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "10.00");

        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), "rq-1", payment.id(), "corto"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), null, payment.id(), WHY))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
    }

    @Test
    void aReaderLimitedToItsOwnPaymentsNeverSeesTheRequestOfAPaymentOfAnotherCashier() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentReversalView mine = requestAs(pay.accountant(), cashPayment(pay, "10.00").id(), "rq-1");

        assertThat(viewReversals().get(pay.cashier(), request(), mine.id()).id()).isEqualTo(mine.id());
        assertThatThrownBy(() -> viewReversals().get(pay.otherCashier(), request(), mine.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(viewReversals().list(pay.otherCashier(), request(), ReversalFilter.none(),
                new PageRequest(0, 50, "requestedAt", false)).items()).isEmpty();
        assertThat(viewReversals().list(pay.cashier(), request(), ReversalFilter.none(),
                new PageRequest(0, 50, "requestedAt", false)).items()).hasSize(1);
        assertThat(viewReversals().list(pay.accountant(), request(), new ReversalFilter("PENDING", null, null),
                new PageRequest(0, 50, "requestedAt", false)).items()).hasSize(1);
        assertThat(viewReversals().list(pay.accountant(), request(), new ReversalFilter("APPROVED", null, null),
                new PageRequest(0, 50, "requestedAt", false)).items()).isEmpty();
    }

    // --- One pending request, rejection, 72 hours ---

    @Test
    void onlyOneRequestWaitsPerPaymentAndAfterARejectionAnotherCanBeMade() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "100.00");
        PaymentReversalView first = requestAs(pay.accountant(), payment.id(), "rq-1");

        assertThatThrownBy(() -> requestAs(pay.administrator(), payment.id(), "rq-2"))
                .isInstanceOf(PaymentReversalPendingException.class);

        PaymentReversalView rejected = decideReversal().reject(pay.administrator(), request(), "rj-1", first.id(), NO);
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decision().reason()).isEqualTo(NO);
        assertThat(rejected.decision().ledgerTransactionId()).isNull();
        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
        assertThat(reversals(pay)).isZero();
        assertThat(audits(pay, "payments.payment.reversal_rejected")).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'payments.payment.reversal_rejected' and reason = ? and approver_id = ?", PaymentsAudit.sha256Hex(NO),
                pay.administrator().accountId())).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and (before_value::text like ? "
                + "or after_value::text like ?)", "%evidencia%", "%evidencia%")).isZero();
        assertThat(getPayment().get(pay.accountant(), request(), payment.id()).reversal())
                .as("a rejected request is history, not the one in force").isNull();

        PaymentReversalView second = requestAs(pay.administrator(), payment.id(), "rq-3");
        assertThat(second.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> decideReversal().approve(secondAdministrator(pay), request(), "ap-x", first.id()))
                .isInstanceOf(PaymentReversalAlreadyDecidedException.class);
    }

    @Test
    void whoRequestedItNeitherRejectsItAndTheRejectionNeedsAReason() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentReversalView requested = requestAs(pay.accountant(), cashPayment(pay, "10.00").id(), "rq-1");

        assertThatThrownBy(() -> decideReversal().reject(pay.accountant(), request(), "rj-1", requested.id(), NO))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> decideReversal().reject(pay.administrator(), request(), "rj-2", requested.id(), "no"))
                .isInstanceOf(InvalidPaymentsValueException.class);
    }

    @Test
    void aRequestExpiresAfter72HoursWithoutNoticeAndANewOneCanBeMade() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "100.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");
        Clock late = Clock.offset(NOW, Duration.ofHours(73));

        assertThatThrownBy(() -> decideReversal(late).approve(pay.administrator(), request(), "ap-late", requested.id()))
                .isInstanceOf(ApprovalExpiredException.class);
        assertThatThrownBy(() -> decideReversal(late).reject(pay.administrator(), request(), "rj-late", requested.id(), NO))
                .isInstanceOf(ApprovalExpiredException.class);
        assertThat(new ViewPaymentReversals(transactionRunner(), new JooqPaymentReversalRepository(dsl),
                new JooqPaymentRepository(dsl), new JooqStudentDirectory(dsl), paymentScope(), late)
                .get(pay.accountant(), request(), requested.id()).status()).isEqualTo("EXPIRED");
        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
        assertThat(paymentOuts(pay)).isZero();

        assertThat(requestReversal(late).request(pay.administrator(), request(), "rq-2", payment.id(), WHY).status())
                .as("the expired one does not block").isEqualTo("PENDING");
    }

    // --- Idempotency ---

    @Test
    void theSameKeyAndTheSameRequestAnswerTheSameResultAndAnotherBodyOrActorIsAMismatch() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "100.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");

        assertThat(requestAs(pay.accountant(), payment.id(), "rq-1").id()).isEqualTo(requested.id());
        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), "rq-1", payment.id(), WHY + " otra"))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> requestAs(pay.administrator(), payment.id(), "rq-1"))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);

        PaymentReversalView approved = decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id());
        PaymentReversalView replay = decideReversal().approve(pay.administrator(), request(), "ap-1", requested.id());
        assertThat(replay.decision().ledgerTransactionId()).isEqualTo(approved.decision().ledgerTransactionId());
        assertThat(reversals(pay)).isEqualTo(1);
        assertThat(paymentOuts(pay)).isEqualTo(1);
        assertThatThrownBy(() -> decideReversal().reject(pay.administrator(), request(), "ap-1", requested.id(), NO))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> decideReversal().approve(secondAdministrator(pay), request(), "ap-1", requested.id()))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> decideReversal().approve(secondAdministrator(pay), request(), "ap-2", requested.id()))
                .as("another key on a request that is decided is a conflict")
                .isInstanceOf(PaymentReversalAlreadyDecidedException.class);
    }

    // --- The charges after the reversal ---

    @Test
    void aChargeWhoseOnlyPaymentWasReversedCanBePaidAgainAndVoided() throws SQLException {
        Pay pay = payerWithTwoCharges();
        List<UUID> charges = chargeIds(pay);
        PaymentDetail full = cashPayment(pay, "1650.00");
        PaymentDetail part = cashPayment(pay, "100.00");
        assertThat(full.allocations()).extracting(PaymentDetail.AllocationView::chargeId).containsExactly(charges.get(0));
        assertThat(part.allocations()).extracting(PaymentDetail.AllocationView::chargeId).containsExactly(charges.get(1));
        decideReversal().approve(pay.administrator(), request(), "ap-1", requestAs(pay.accountant(), full.id(), "rq-1").id());
        decideReversal().approve(pay.administrator(), request(), "ap-2", requestAs(pay.accountant(), part.id(), "rq-2").id());

        // The allocations are still rows (insert-only) but stop counting: the first charge takes its whole total again.
        assertThat(count(pay, "select count(*) from payments_payment_allocation where institution_id = ?")).isEqualTo(2);
        assertThat(new JooqPaymentAllocationRepository(dsl).allocatedByCharge(new InstitutionId(pay.institution()), charges))
                .isEmpty();
        assertThat(new JooqPaymentAllocationRepository(dsl).chargeHasAllocations(new InstitutionId(pay.institution()),
                charges.get(1))).isFalse();
        PaymentDetail again = cashPayment(pay, "1650.00");
        assertThat(again.allocations()).extracting(PaymentDetail.AllocationView::chargeId).containsExactly(charges.get(0));
        assertThat(again.allocations()).extracting(PaymentDetail.AllocationView::amount).containsExactly(hnl("1650.00"));

        // The second charge only had a reversed payment: it is voided like one nobody paid.
        voidChargeWithPayments().voidCharge(pay.env().actor(), request(), "void-1", charges.get(1),
                "Cargo emitido por error de captura");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("0.00");
    }

    @Test
    void aPaymentWithRemainderAsCreditReturnsTheCreditWithTheRestOfTheEntry() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        PaymentDetail payment = cashPayment(pay, "2000.00");
        assertThat(payment.unallocated()).isEqualTo(hnl("350.00"));
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("-350.00");

        decideReversal().approve(pay.administrator(), request(), "ap-1", requestAs(pay.accountant(), payment.id(), "rq-1").id());

        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("1650.00");
        assertThat(expectedCash(pay)).isEqualByComparingTo("500.00");
    }

    // --- Concurrency ---

    @Test
    void twoApprovalsAtTheSameTimeLeaveExactlyOneReversalAndOnePaymentOut() throws Exception {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "2000.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");
        AuthenticatedActor second = secondAdministrator(pay);

        List<Object> outcomes = race(List.of(
                () -> decideReversal().approve(pay.administrator(), request(), "ap-a", requested.id()),
                () -> decideReversal().approve(second, request(), "ap-b", requested.id())));

        assertThat(outcomes.stream().filter(PaymentReversalView.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(Throwable.class::isInstance)).hasSize(1)
                .allSatisfy(failure -> assertThat(failure).isInstanceOfAny(PaymentReversalAlreadyDecidedException.class,
                        PaymentNotReversibleException.class));
        assertThat(reversals(pay)).isEqualTo(1);
        assertThat(paymentOuts(pay)).isEqualTo(1);
        assertThat(expectedCash(pay)).isEqualByComparingTo("500.00");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("3300.00");
    }

    @Test
    void anApprovalAndARejectionAtTheSameTimeLeaveOneDecision() throws Exception {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "2000.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");
        AuthenticatedActor second = secondAdministrator(pay);

        List<Object> outcomes = race(List.of(
                () -> decideReversal().approve(pay.administrator(), request(), "ap-a", requested.id()),
                () -> decideReversal().reject(second, request(), "rj-b", requested.id(), NO)));

        assertThat(outcomes.stream().filter(PaymentReversalView.class::isInstance)).hasSize(1);
        assertThat(count(pay, "select count(*) from payments_payment_reversal_decision where institution_id = ?")).isEqualTo(1);
        boolean approved = reversals(pay) == 1;
        assertThat(status(pay, payment.id())).isEqualTo(approved ? "reversed" : "confirmed");
        assertThat(paymentOuts(pay)).isEqualTo(approved ? 1 : 0);
    }

    @Test
    void anApprovalAtTheSameTimeAsTheCloseOfTheSessionLeavesTheCashAndTheLedgerInAgreement() throws Exception {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "2000.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");

        List<Object> outcomes = race(List.of(
                () -> decideReversal().approve(pay.administrator(), request(), "ap-a", requested.id()),
                () -> {
                    closeSession(pay, "2500.00");
                    return "closed";
                }));

        boolean reversed = status(pay, payment.id()).equals("reversed");
        assertThat(paymentOuts(pay)).isEqualTo(reversed ? 1 : 0);
        assertThat(reversals(pay)).isEqualTo(reversed ? 1 : 0);
        if (!reversed) {
            assertThat(outcomes.stream().filter(Throwable.class::isInstance)).anySatisfy(failure -> assertThat(failure)
                    .isInstanceOf(CashSessionNotOpenException.class));
        } else {
            // The close declared 2500.00 but the expected cash fell to 500.00: it needed a reason, so it was refused.
            assertThat(outcomes.stream().filter(Throwable.class::isInstance)).hasSize(1);
        }
    }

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

    // --- What the database repeats, by SQL as the owner (bound by every trigger) ---

    @Test
    void theDatabaseRefusesADecisionByTheRequesterAndAnUpdateOrDeleteOfTheRecords() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentReversalView requested = requestAs(pay.accountant(), cashPayment(pay, "10.00").id(), "rq-1");

        assertThatThrownBy(() -> rawDecision(pay, pay.accountant().accountId(), requested.id()))
                .hasMessageContaining("never approves or rejects it");
        assertThatThrownBy(() -> ownerExec(pay, "update payments_payment_reversal_request set reason = 'x' where id = ?",
                requested.id())).hasMessageContaining("append-only");
        assertThatThrownBy(() -> ownerExec(pay, "delete from payments_payment_reversal_request where id = ?", requested.id()))
                .hasMessageContaining("append-only");
        decideReversal().reject(pay.administrator(), request(), "rj-1", requested.id(), NO);
        assertThatThrownBy(() -> ownerExec(pay, "update payments_payment_reversal_decision set reason = 'x' where request_id = ?",
                requested.id())).hasMessageContaining("append-only");
        assertThatThrownBy(() -> ownerExec(pay, "delete from payments_payment_reversal_decision where request_id = ?",
                requested.id())).hasMessageContaining("append-only");
    }

    @Test
    void theDatabaseRefusesAnApprovalWithoutTheReversalAndAStatusMoveWithoutAnApproval() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "10.00");
        PaymentReversalView requested = requestAs(pay.accountant(), payment.id(), "rq-1");

        assertThatThrownBy(() -> ownerExecAs(pay, pay.administrator().accountId(),
                "insert into payments_payment_reversal_decision (institution_id, id, request_id, decision, ledger_transaction_id, "
                        + "decided_by, request_key, request_hash) values (?, ?, ?, 'APPROVED', ?, ?, ?, ?)", pay.institution(),
                UUID.randomUUID(), requested.id(), UUID.randomUUID(), pay.administrator().accountId(), "db-" + UUID.randomUUID(),
                ONE)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> ownerExec(pay, "update payments_payment set status = 'reversed' where id = ?", payment.id()))
                .hasMessageContaining("reversed with an approval whose reversal was posted in this transaction");
        assertThatThrownBy(() -> ownerExec(pay, "update payments_payment set status = 'rejected' where id = ?", payment.id()))
                .hasMessageContaining("moves forward only");
        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
    }

    @Test
    void theDatabaseRefusesACashPaymentInsertedAlreadyReversed() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "10.00");

        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), "insert into payments_payment select * from "
                + "jsonb_populate_record(null::payments_payment, (select to_jsonb(p) || jsonb_build_object('id', "
                + "gen_random_uuid(), 'status', 'reversed') from payments_payment p where p.id = ?))", payment.id()))
                .hasMessageContaining("a payment is not inserted reversed");
        assertThat(status(pay, payment.id())).isEqualTo("confirmed");
    }

    @Test
    void aReversalOfThePaymentsWithoutAnApprovalNeverCommitsAndNeitherDoesAPaymentOutNobodyClaims() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "10.00");
        UUID original = firstId(pay.institution(), "select ledger_transaction_id from payments_payment where institution_id = ? "
                + "and id = ?", pay.institution(), payment.id());

        assertThatThrownBy(() -> transactionRunner().execute(pay.administrator().securityContext(request()), () -> ledger()
                .reverseCharge(new LedgerPostingApi.Actor(pay.institution(), pay.administrator().accountId(), "staff",
                        UUID.randomUUID()), new LedgerPostingApi.ChargeReversal(original, "payments", today(),
                        "Payment reversed: see payments_payment_reversal", "forged-reversal"))))
                .hasMessageContaining("result of an approved request");
        assertThat(reversals(pay)).isZero();

        assertThatThrownBy(() -> transactionRunner().execute(pay.administrator().securityContext(request()),
                () -> cashPaymentReversals().recordPaymentOut(pay.administrator(), UUID.randomUUID(), payment.id(),
                        payment.cashSessionId(), hnl("10.00"))))
                .hasMessageContaining("claimed by an approved reversal");
        assertThat(paymentOuts(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesARequestThatIsNotTheAuthorsOrForAnotherAmount() throws SQLException {
        Pay pay = payerWithTwoCharges();
        PaymentDetail payment = cashPayment(pay, "10.00");

        assertThatThrownBy(() -> rawRequest(pay, pay.administrator().accountId(), pay.accountant().accountId(), payment.id(),
                "10.00")).hasMessageContaining("written by its author");
        assertThatThrownBy(() -> rawRequest(pay, pay.accountant().accountId(), pay.accountant().accountId(), payment.id(),
                "11.00")).hasMessageContaining("with its student, amount and currency");
    }

    // --- Helpers ---

    private void rawDecision(Pay pay, UUID actor, UUID request) throws SQLException {
        ownerExecAs(pay, actor, "insert into payments_payment_reversal_decision (institution_id, id, request_id, decision, "
                + "reason, decided_by, request_key, request_hash) values (?, ?, ?, 'REJECTED', ?, ?, ?, ?)", pay.institution(),
                UUID.randomUUID(), request, NO, actor, "db-" + UUID.randomUUID(), ONE);
    }

    private void rawRequest(Pay pay, UUID actor, UUID author, UUID payment, String amount) throws SQLException {
        ownerExecAs(pay, actor, "insert into payments_payment_reversal_request (institution_id, id, payment_id, student_id, "
                + "amount, currency, reason, requested_by, request_key, request_hash) values (?, ?, ?, ?, ?::numeric, 'HNL', ?, "
                + "?, ?, ?)", pay.institution(), UUID.randomUUID(), payment, pay.student(0), amount, WHY, author,
                "db-" + UUID.randomUUID(), ONE);
    }

    private void ownerExecAs(Pay pay, UUID actor, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            try (var context = c.prepareStatement("select set_config('app.actor_id', ?, true)")) {
                context.setString(1, actor.toString());
                context.execute();
            }
            exec(c, sql, parameters);
            c.commit();
        }
    }

    private void ownerExec(Pay pay, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, sql, parameters);
            c.commit();
        }
    }

    private void ownerExecWithdrawal(Pay pay, UUID session, UUID cashier, String amount) throws SQLException {
        ownerExecAs(pay, cashier, "insert into cashbox_movement (institution_id, id, session_id, type, amount, currency, "
                + "request_key, request_hash, created_by) values (?, ?, ?, 'withdrawal', ?::numeric, 'HNL', ?, ?, ?)",
                pay.institution(), UUID.randomUUID(), session, amount, "w-" + UUID.randomUUID(), ONE, cashier);
    }
}
