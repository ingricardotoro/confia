package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.cashbox.domain.CashExpectedNegativeException;
import com.confia.kernel.InstitutionId;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.domain.CreditRefundAlreadyDecidedException;
import com.confia.payments.domain.CreditRefundedException;
import com.confia.payments.domain.RefundExceedsAvailableException;
import com.confia.shared.security.AuthenticatedActor;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Races and rejected commands of the credit refund (docs/cortes/payments-credit-refund.md). */
class CreditRefundRaceIT extends PaymentsFixture {

    private static final String WHY = "El encargado pide la devolucion del saldo";
    private static final String REV = "Cobro duplicado del mismo recibo de caja";
    private UUID guardian;

    private Pay credit() throws SQLException {
        Pay pay = seedPayments(2, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        guardian = UUID.randomUUID();
        ownerExec(pay, "insert into guardians_guardian (institution_id, id, guardian_code, first_name, last_name) "
                + "values (?, ?, ?, 'Tutora', 'De Prueba')", pay.institution(), guardian, "G-" + guardian.toString().substring(0, 8));
        ownerExec(pay, "insert into guardians_guardian_student (institution_id, id, guardian_id, student_id, relationship, "
                + "financial_responsibility_percent, valid_from, created_by) values (?, ?, ?, ?, 'MOTHER', 100, "
                + "date '2026-01-01', ?)", pay.institution(), UUID.randomUUID(), guardian, pay.student(0),
                pay.administrator().accountId());
        registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(0), "1380.00"));
        return pay;
    }

    private void ownerExec(Pay pay, String sql, Object... parameters) throws SQLException {
        try (java.sql.Connection c = com.confia.support.StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, sql, parameters);
            c.commit();
        }
    }

    private CreditRefundView ask(Pay pay, String method, String amount) {
        return requestCreditRefund().request(pay.accountant(), request(), "rq-" + UUID.randomUUID(), pay.student(0), guardian,
                method, amount, WHY);
    }

    private CreditRefundView approved(Pay pay, String method, String amount) {
        return decideCreditRefund().approve(pay.administrator(), request(), "ap-" + UUID.randomUUID(),
                ask(pay, method, amount).id());
    }

    private long count(Pay pay, String sql) throws SQLException {
        return scalar(pay.institution(), sql, pay.institution());
    }

    private UUID firstPayment(Pay pay) throws SQLException {
        return firstId(pay.institution(), "select id from payments_payment where institution_id = ? and student_id = ? "
                + "order by registered_at limit 1", pay.institution(), pay.student(0));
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

    @Test
    void reversalApprovalRacingRefundApprovalNeverBoth() throws Exception {
        for (int r = 0; r < 3; r++) {
            final int round = r;
            Pay pay = credit();
            UUID payment = firstPayment(pay);
            UUID reversal = requestReversal().request(pay.accountant(), request(), "rv-" + round, payment, REV).id();
            CreditRefundView refund = ask(pay, "CASH", "300.00");
            AuthenticatedActor second = actorOf(pay.institution(), "administrator");

            List<Object> outcomes = race(List.of(
                    () -> decideReversal().approve(pay.administrator(), request(), "rva-" + round, reversal),
                    () -> decideCreditRefund().approve(second, request(), "ap-" + round, refund.id())));

            String status = getPayment().get(pay.accountant(), request(), payment).status();
            long lines = count(pay, "select count(*) from payments_credit_refund_line where institution_id = ?");
            assertThat(outcomes).as("round %s: %s", round, outcomes).filteredOn(o -> o instanceof Throwable)
                    .singleElement().satisfiesAnyOf(
                            e -> assertThat(e).isInstanceOf(CreditRefundedException.class),
                            e -> assertThat(e).isInstanceOf(RefundExceedsAvailableException.class));
            assertThat(status.equals("reversed") && lines > 0).as("reversed with live lines").isFalse();
            assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        }
    }

    @Test
    void approvalAfterReversalIsRefusedAndWritesNothing() throws Exception {
        Pay pay = credit();
        UUID payment = firstPayment(pay);
        CreditRefundView refund = ask(pay, "CASH", "300.00");
        UUID reversal = requestReversal().request(pay.accountant(), request(), "rv-1", payment, REV).id();
        decideReversal().approve(pay.administrator(), request(), "rva-1", reversal);
        long auditsBefore = count(pay, "select count(*) from shared_audit_log where institution_id = ?");

        Object outcome;
        try {
            outcome = decideCreditRefund().approve(pay.administrator(), request(), "ap-1", refund.id());
        } catch (RuntimeException e) {
            outcome = e;
        }

        assertThat(outcome).isInstanceOf(RefundExceedsAvailableException.class);
        assertThat(count(pay, "select count(*) from payments_credit_refund_decision where institution_id = ?")).isZero();
        assertThat(count(pay, "select count(*) from payments_credit_refund_line where institution_id = ?")).isZero();
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ?")).isEqualTo(auditsBefore);
    }

    @Test
    void twoTransferDeliveriesAtTheSameTimeDeliverOnce() throws Exception {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "BANK_TRANSFER", "300.00");

        List<Object> outcomes = race(List.of(
                () -> deliverCreditRefund().deliverTransfer(pay.cashier(), request(), "dl-a", approved.id(), "BAC", "TRF-0001"),
                () -> deliverCreditRefund().deliverTransfer(pay.accountant(), request(), "dl-b", approved.id(), "BAC", "TRF-0002")));

        assertThat(outcomes).as("%s", outcomes).filteredOn(o -> o instanceof CreditRefundView).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof Throwable).singleElement()
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        assertThat(count(pay, "select count(*) from ledger_transaction where institution_id = ? and kind = 'REFUND'")).isEqualTo(1);
        assertThat(count(pay, "select count(*) from payments_credit_refund_delivery where institution_id = ?")).isEqualTo(1);
    }

    @Test
    void twoCashDeliveriesOfTheSameCashierNeverTakeTheExpectedBelowZero() throws Exception {
        Pay pay = credit();
        openSession(pay.otherCashier(), "400.00");
        CreditRefundView a = approved(pay, "CASH", "250.00");
        CreditRefundView b = approved(pay, "CASH", "250.00");

        List<Object> outcomes = race(List.of(
                () -> deliverCreditRefund().deliverCash(pay.otherCashier(), request(), "dl-a", a.id()),
                () -> deliverCreditRefund().deliverCash(pay.otherCashier(), request(), "dl-b", b.id())));

        assertThat(outcomes).as("%s", outcomes).filteredOn(o -> o instanceof CreditRefundView).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof Throwable).singleElement()
                .isInstanceOf(CashExpectedNegativeException.class);
        assertThat(decimal(pay.institution(), "select s.opening_float + coalesce(sum(case when m.type in ('withdrawal', "
                + "'payment_out', 'refund_out') then -m.amount else m.amount end), 0) from cashbox_session s left join "
                + "cashbox_movement m on m.institution_id = s.institution_id and m.session_id = s.id where s.institution_id = ? "
                + "and s.cashier_id = '" + pay.otherCashier().accountId() + "' and s.status = 'open' group by s.id, s.opening_float",
                pay.institution())).isEqualByComparingTo(new BigDecimal("150.00"));
    }

    @Test
    void cashDeliveryAndCashPaymentOfTheSameStudentInTheSameSessionDoNotDeadlock() throws Exception {
        Pay pay = credit();
        CreditRefundView approved = approved(pay, "CASH", "300.00");

        List<Object> outcomes = race(List.of(
                () -> deliverCreditRefund().deliverCash(pay.cashier(), request(), "dl-a", approved.id()),
                () -> registerPayment().register(pay.cashier(), request(), "pay-x", cash(pay.student(0), "50.00"))));

        assertThat(outcomes).as("%s", outcomes).noneMatch(o -> o instanceof Throwable);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
    }
}
