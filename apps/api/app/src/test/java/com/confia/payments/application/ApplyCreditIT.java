package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.application.CreditViews.CreditApplicationView;
import com.confia.payments.application.CreditViews.CurrencyCredit;
import com.confia.payments.application.CreditViews.StudentCredit;
import com.confia.payments.domain.IdempotencyKeyRequiredException;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.NothingToApplyException;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.support.StaffRoleFixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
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
 * The application of the credit balance of a student against a real PostgreSQL (docs/cortes/payments-credit-apply.md): what a payment
 * left over is applied, by a person, to the open charges of the same student oldest first, with no entry in the ledger; the preview, the
 * history, the audit trail, the permanent key, two applications at the same time, the isolation between institutions, the reversal of a
 * payment whose remainder was applied, and the rules the database repeats in triggers. The institution is seeded with a fictional
 * concept of 800.00 and a fictional 10 % tax, so each charge is 880.00. Accounts, prices and people are fictional.
 */
class ApplyCreditIT extends PaymentsFixture {

    private static final LocalDate APRIL = LocalDate.parse("2027-04-01");
    private static final String WHY = "Cobro duplicado del mismo recibo de caja";

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    /** A student with the charge of February (880.00) and the cashier of the open session. */
    private Pay payer() throws SQLException {
        Pay pay = seedPayments(1, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        return pay;
    }

    private PaymentDetail cashPayment(Pay pay, String amount) {
        return registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(0), amount));
    }

    private StudentCredit credit(Pay pay) {
        return viewCredit().view(pay.cashier(), request(), pay.student(0));
    }

    private CreditApplicationView apply(Pay pay, String key) {
        return applyCredit().apply(pay.cashier(), request(), key, pay.student(0), "HNL");
    }

    private long count(Pay pay, String sql, Object... parameters) throws SQLException {
        Object[] all = new Object[parameters.length + 1];
        all[0] = pay.institution();
        System.arraycopy(parameters, 0, all, 1, parameters.length);
        return scalar(pay.institution(), sql, all);
    }

    private long applications(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_credit_application where institution_id = ?");
    }

    private long allocations(Pay pay) throws SQLException {
        return count(pay, "select count(*) from payments_payment_allocation where institution_id = ?");
    }

    private long ledgerTransactions(Pay pay) throws SQLException {
        return count(pay, "select count(*) from ledger_transaction where institution_id = ?");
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

    /** What payments that were not reversed have covered of the charge, zero when nothing. */
    private Money covered(Pay pay, UUID charge) throws SQLException {
        return Money.of(decimal(pay.institution(), "select coalesce(sum(a.amount), 0) from payments_payment_allocation a join "
                + "payments_payment p on p.institution_id = a.institution_id and p.id = a.payment_id where a.institution_id = ? "
                + "and a.charge_id = ? and p.status <> 'reversed'", pay.institution(), charge), CurrencyCode.HNL);
    }

    private BigDecimal allocatedBy(Pay pay, UUID payment) throws SQLException {
        return decimal(pay.institution(), "select coalesce(sum(amount), 0) from payments_payment_allocation where "
                + "institution_id = ? and payment_id = ?", pay.institution(), payment);
    }

    // --- The acceptance criterion of the cut ---

    @Test
    void theCreditOfAPaymentIsAppliedToTheNewChargeAndTheLedgerDoesNotMove() throws SQLException {
        Pay pay = payer();
        // A payment of 1,380.00 pays the charge of February (880.00) and leaves 500.00 as credit.
        PaymentDetail payment = cashPayment(pay, "1380.00");
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("-500.00");

        CurrencyCredit before = credit(pay).credits().get(0);
        assertThat(before.available()).isEqualTo(hnl("500.00"));
        assertThat(before.applicable().isZero()).as("no open charge yet").isTrue();
        assertThat(before.preview()).isEmpty();
        long allocationsBefore = allocations(pay);
        assertThatThrownBy(() -> apply(pay, "k-0")).as("no open charge, nothing to apply")
                .isInstanceOf(NothingToApplyException.class);
        assertThat(applications(pay)).isZero();
        assertThat(allocations(pay)).isEqualTo(allocationsBefore);

        // A new charge of 880.00 appears.
        accrue(pay.env(), "mar", MARCH);
        UUID march = chargeIds(pay).get(1);
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("380.00");
        CurrencyCredit preview = credit(pay).credits().get(0);
        assertThat(preview.available()).isEqualTo(hnl("500.00"));
        assertThat(preview.applicable()).isEqualTo(hnl("500.00"));
        assertThat(preview.remaining().isZero()).isTrue();
        assertThat(preview.preview()).singleElement().satisfies(line -> {
            assertThat(line.paymentId()).isEqualTo(payment.id());
            assertThat(line.chargeId()).isEqualTo(march);
            assertThat(line.amount()).isEqualTo(hnl("500.00"));
            assertThat(line.charge()).as("the charge is named for the reader").isNotNull();
        });
        long ledgerBefore = ledgerTransactions(pay);

        CreditApplicationView applied = apply(pay, "k-1");

        assertThat(applied.amount()).isEqualTo(hnl("500.00"));
        assertThat(applied.studentId()).isEqualTo(pay.student(0));
        assertThat(applied.appliedBy()).isEqualTo(pay.cashier().accountId());
        assertThat(applied.lines()).singleElement().satisfies(line -> {
            assertThat(line.paymentId()).isEqualTo(payment.id());
            assertThat(line.chargeId()).isEqualTo(march);
            assertThat(line.amount()).isEqualTo(hnl("500.00"));
        });
        assertThat(covered(pay, march)).as("the new charge is covered by 500.00").isEqualTo(hnl("500.00"));
        assertThat(hnl("880.00").subtract(covered(pay, march))).as("and keeps 380.00 pending").isEqualTo(hnl("380.00"));
        assertThat(credit(pay).credits()).as("the credit that can be applied is zero").isEmpty();
        assertThat(owed(pay, pay.student(0))).as("the balance of the ledger did not change").isEqualByComparingTo("380.00");
        assertThat(ledgerTransactions(pay)).as("no entry was posted").isEqualTo(ledgerBefore);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        assertThat(allocatedBy(pay, payment.id())).isEqualByComparingTo("1380.00");
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'payments.credit.applied' and entity_id = ? and after_value->>'amount' = '500.0000' "
                + "and after_value->>'studentId' = ?", applied.id().toString(), pay.student(0).toString()))
                .as("the application is in the audit trail").isEqualTo(1);
        Page<CreditApplicationView> history = listCreditApplications().list(pay.accountant(), request(), pay.student(0),
                new PageRequest(0, 50, "appliedAt", false));
        assertThat(history.total()).isEqualTo(1);
        assertThat(history.items().get(0).id()).isEqualTo(applied.id());
        assertThat(history.items().get(0).lines()).hasSize(1);
    }

    // --- More credit than debt, more debt than credit, several payments ---

    @Test
    void moreCreditThanDebtAppliesWhatFitsAndTheRestStaysAsCredit() throws SQLException {
        Pay pay = seedPayments(1, "800.00", "10");
        PaymentDetail payment = cashPayment(pay, "3000.00");
        assertThat(credit(pay).credits().get(0).available()).isEqualTo(hnl("3000.00"));
        accrueFebruary(pay.env(), "feb");

        CreditApplicationView applied = apply(pay, "k-1");

        assertThat(applied.amount()).isEqualTo(hnl("880.00"));
        CurrencyCredit left = credit(pay).credits().get(0);
        assertThat(left.available()).isEqualTo(hnl("2120.00"));
        assertThat(left.applicable().isZero()).isTrue();
        assertThat(owed(pay, pay.student(0))).as("the credit is still negative: 880 - 3000").isEqualByComparingTo("-2120.00");
        assertThat(allocatedBy(pay, payment.id())).isEqualByComparingTo("880.00");
        assertThatThrownBy(() -> apply(pay, "k-2")).isInstanceOf(NothingToApplyException.class);
    }

    @Test
    void moreDebtThanCreditAppliesAllTheCreditAndLeavesTheChargePartlyOpen() throws SQLException {
        Pay pay = payer();
        cashPayment(pay, "1000.00");
        accrue(pay.env(), "mar", MARCH);
        accrue(pay.env(), "apr", APRIL);

        CreditApplicationView applied = apply(pay, "k-1");

        assertThat(applied.amount()).isEqualTo(hnl("120.00"));
        assertThat(applied.lines()).singleElement().satisfies(line -> assertThat(line.chargeId()).isEqualTo(chargeIds(pay).get(1)));
        assertThat(credit(pay).credits()).isEmpty();
        assertThat(owed(pay, pay.student(0))).isEqualByComparingTo("1640.00");
    }

    @Test
    void severalPaymentsGiveOldestFirstAndTheChargesReceiveInTheOrderOfARegistration() throws SQLException {
        Pay pay = payer();
        PaymentDetail first = cashPayment(pay, "1000.00");
        PaymentDetail second = cashPayment(pay, "500.00");
        accrue(pay.env(), "mar", MARCH);
        accrue(pay.env(), "apr", APRIL);
        List<UUID> charges = chargeIds(pay);

        CreditApplicationView applied = apply(pay, "k-1");

        assertThat(applied.amount()).isEqualTo(hnl("620.00"));
        assertThat(applied.lines()).extracting(CreditViews.LineView::paymentId, CreditViews.LineView::chargeId,
                CreditViews.LineView::amount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(first.id(), charges.get(1), hnl("120.00")),
                        org.assertj.core.groups.Tuple.tuple(second.id(), charges.get(1), hnl("500.00")));
        assertThat(covered(pay, charges.get(1))).isEqualTo(hnl("620.00"));
        assertThat(covered(pay, charges.get(2))).isEqualTo(hnl("0"));
        assertThat(listCreditApplications().list(pay.cashier(), request(), pay.student(0),
                new PageRequest(0, 50, "appliedAt", false)).items().get(0).lines())
                .extracting(CreditViews.LineView::paymentId).containsExactly(first.id(), second.id());
    }

    @Test
    void aCurrencyWithoutCreditAppliesNothingAndAnUnknownCurrencyIsRefused() throws SQLException {
        Pay pay = payer();
        cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);

        assertThatThrownBy(() -> applyCredit().apply(pay.cashier(), request(), "k-usd", pay.student(0), "USD"))
                .isInstanceOf(NothingToApplyException.class);
        assertThatThrownBy(() -> applyCredit().apply(pay.cashier(), request(), "k-xyz", pay.student(0), "XYZ"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(applications(pay)).isZero();
        assertThat(credit(pay).credits()).extracting(CurrencyCredit::currency).containsExactly(CurrencyCode.HNL);
    }

    @Test
    void aDeclaredTransferAndAVoidedChargeAddNothingToTheCreditOrToTheDebt() throws SQLException {
        Pay pay = payer();
        registerPayment().register(pay.cashier(), request(), "declared-1", transfer(pay.student(0), "700.00", "BAC-000111"));
        assertThat(credit(pay).credits()).as("a declared transfer is not credit").isEmpty();
        voidCharge().voidCharge(pay.administrator(), request(), "void-1", chargeIds(pay).get(0), REASON);
        cashPayment(pay, "1000.00");

        assertThat(credit(pay).credits().get(0).available()).isEqualTo(hnl("1000.00"));
        assertThat(credit(pay).credits().get(0).applicable().isZero()).as("a voided charge receives nothing").isTrue();
        assertThatThrownBy(() -> apply(pay, "k-1")).isInstanceOf(NothingToApplyException.class);
    }

    // --- Keys ---

    @Test
    void theSameKeyAndTheSameRequestAnswerTheSameApplicationAndAnotherBodyOrActorIsAMismatch() throws SQLException {
        Pay pay = payer();
        cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);
        CreditApplicationView applied = apply(pay, "k-1");
        long allocationsAfter = allocations(pay);

        CreditApplicationView replay = apply(pay, "k-1");

        assertThat(replay).as("the same answer, line by line").isEqualTo(applied);
        assertThat(allocations(pay)).isEqualTo(allocationsAfter);
        assertThat(applications(pay)).isEqualTo(1);
        assertThat(count(pay, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'payments.credit.applied'")).isEqualTo(1);
        assertThatThrownBy(() -> applyCredit().apply(pay.cashier(), request(), "k-1", pay.student(0), "USD"))
                .as("another body").isInstanceOf(IdempotencyPayloadMismatchException.class);
        AuthenticatedActor other = pay.otherCashier();
        assertThatThrownBy(() -> applyCredit().apply(other, request(), "k-1", pay.student(0), "HNL"))
                .as("another actor").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> applyCredit().apply(pay.cashier(), request(), null, pay.student(0), "HNL"))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> applyCredit().apply(pay.cashier(), request(), "k 1 with spaces and é", pay.student(0),
                "HNL")).isInstanceOf(InvalidPaymentsValueException.class);
    }

    // --- Isolation ---

    @Test
    void aStudentOfAnotherInstitutionIsNotFoundAndItsTablesAreInvisible() throws SQLException {
        Pay pay = payer();
        cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);
        apply(pay, "k-1");
        Pay other = seedPayments(1, "800.00", "10");

        assertThatThrownBy(() -> viewCredit().view(other.cashier(), request(), pay.student(0)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> applyCredit().apply(other.cashier(), request(), "k-x", pay.student(0), "HNL"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> listCreditApplications().list(other.cashier(), request(), pay.student(0),
                new PageRequest(0, 50, "appliedAt", false))).isInstanceOf(ResourceNotFoundException.class);
        assertThat(countVisibleAsApplication(pay.institution(), "payments_credit_application")).isEqualTo(1);
        assertThat(countVisibleAsApplication(pay.institution(), "payments_credit_application_line")).isEqualTo(1);
        assertThat(countVisibleAsApplication(other.institution(), "payments_credit_application"))
                .as("another institution reads nothing").isZero();
        assertThat(countVisibleAsApplication(other.institution(), "payments_credit_application_line")).isZero();
    }

    // --- Concurrency ---

    @Test
    void twoApplicationsAtTheSameTimeNeverApplyMoreThanThePaymentLeft() throws Exception {
        Pay pay = payer();
        PaymentDetail payment = cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);

        List<Object> outcomes = race(List.of(() -> apply(pay, "k-a"), () -> apply(pay, "k-b")));

        assertThat(outcomes.stream().filter(CreditApplicationView.class::isInstance)).as("one application").hasSize(1);
        assertThat(outcomes.stream().filter(Throwable.class::isInstance)).singleElement()
                .as("the second one sees what the first applied").isInstanceOf(NothingToApplyException.class);
        assertThat(applications(pay)).isEqualTo(1);
        assertThat(allocatedBy(pay, payment.id())).as("the payment is applied exactly once").isEqualByComparingTo("1380.00");
        assertThat(covered(pay, chargeIds(pay).get(1))).isEqualTo(hnl("500.00"));
    }

    @Test
    void twoRequestsWithTheSameKeyAtTheSameTimeAnswerTheSameApplication() throws Exception {
        Pay pay = payer();
        cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);

        List<Object> outcomes = race(List.of(() -> apply(pay, "k-same"), () -> apply(pay, "k-same")));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome).isInstanceOf(CreditApplicationView.class));
        assertThat(((CreditApplicationView) outcomes.get(0)).id()).isEqualTo(((CreditApplicationView) outcomes.get(1)).id());
        assertThat(applications(pay)).isEqualTo(1);
        assertThat(count(pay, "select count(*) from payments_credit_application_line where institution_id = ?")).isEqualTo(1);
    }

    @Test
    void anApplicationAtTheSameTimeAsARegistrationNeverOverAllocatesAChargeOrAPayment() throws Exception {
        Pay pay = payer();
        PaymentDetail payment = cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);

        List<Object> outcomes = race(List.of(() -> apply(pay, "k-a"),
                () -> registerPayment().register(pay.cashier(), request(), "pay-race", cash(pay.student(0), "880.00"))));

        // The registration always succeeds. The application succeeds when it goes first; when the registration goes first it
        // covers the charge whole and the application finds nothing open, which is the refusal of the rule, not a failure.
        assertThat(outcomes.get(1)).as("the registration: %s", outcomes).isNotInstanceOf(Throwable.class);
        assertThat(outcomes.get(0)).as("the application: %s", outcomes)
                .satisfiesAnyOf(applied -> assertThat(applied).isInstanceOf(CreditApplicationView.class),
                        refused -> assertThat(refused).isInstanceOf(NothingToApplyException.class));
        UUID march = chargeIds(pay).get(1);
        assertThat(covered(pay, march).compareTo(hnl("880.00"))).isLessThanOrEqualTo(0);
        assertThat(allocatedBy(pay, payment.id()).compareTo(new BigDecimal("1380.00"))).isLessThanOrEqualTo(0);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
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

    // --- The reversal afterwards ---

    @Test
    void reversingThePaymentWhoseRemainderWasAppliedOpensTheChargesAgain() throws SQLException {
        Pay pay = payer();
        PaymentDetail payment = cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);
        apply(pay, "k-1");
        List<UUID> charges = chargeIds(pay);
        assertThat(covered(pay, charges.get(1))).isEqualTo(hnl("500.00"));

        decideReversal().approve(pay.administrator(), request(), "ap-1",
                requestReversal().request(pay.accountant(), request(), "rq-1", payment.id(), WHY).id());

        assertThat(covered(pay, charges.get(0))).as("the charge of February is open again").isEqualTo(hnl("0"));
        assertThat(covered(pay, charges.get(1))).as("and so is the one that received the credit").isEqualTo(hnl("0"));
        assertThat(owed(pay, pay.student(0))).as("the ledger is back to the two charges").isEqualByComparingTo("1760.00");
        assertThat(credit(pay).credits()).as("a reversed payment gives no credit").isEmpty();
        assertThat(applications(pay)).as("the record of the application stays").isEqualTo(1);
        assertThat(ledger().unbalancedTransactions(new InstitutionId(pay.institution()))).isEmpty();
        assertThatThrownBy(() -> apply(pay, "k-2")).isInstanceOf(NothingToApplyException.class);
    }

    // --- What the database repeats, by SQL as the owner (bound by every trigger) ---

    @Test
    void theDatabaseRefusesToEditOrDeleteAnApplicationOrItsLinkAndATruncate() throws SQLException {
        Pay pay = payer();
        cashPayment(pay, "1380.00");
        accrue(pay.env(), "mar", MARCH);
        apply(pay, "k-1");

        for (String sql : List.of("update payments_credit_application set amount = 1 where institution_id = ?",
                "delete from payments_credit_application where institution_id = ?",
                "update payments_credit_application_line set position = 9 where institution_id = ?",
                "delete from payments_credit_application_line where institution_id = ?",
                "truncate payments_credit_application_line", "truncate payments_credit_application")) {
            assertThatThrownBy(() -> ownerExec(pay, sql, sql.startsWith("truncate") ? new Object[0] : new Object[] {pay.institution()}))
                    .as(sql).isInstanceOf(SQLException.class);
        }
        assertThat(applications(pay)).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesAnApplicationThatIsNotTheSumOfItsLinesOrNotItsAuthors() throws SQLException {
        Pay pay = payer();
        UUID application = UUID.randomUUID();

        assertThatThrownBy(() -> ownerExecAs(pay, pay.cashier().accountId(), "insert into payments_credit_application "
                + "(institution_id, id, student_id, currency, amount, applied_by, request_key, request_hash) values "
                + "(?, ?, ?, 'HNL', 10, ?, 'raw-1', ?)", pay.institution(), application, pay.student(0),
                pay.cashier().accountId(), "a".repeat(64))).as("an application with no lines never commits")
                .isInstanceOf(SQLException.class).hasMessageContaining("a credit application is the sum of the allocations linked to it");
        assertThatThrownBy(() -> ownerExecAs(pay, pay.accountant().accountId(), "insert into payments_credit_application "
                + "(institution_id, id, student_id, currency, amount, applied_by, request_key, request_hash) values "
                + "(?, ?, ?, 'HNL', 10, ?, 'raw-2', ?)", pay.institution(), UUID.randomUUID(), pay.student(0),
                pay.cashier().accountId(), "a".repeat(64))).as("written by another account").isInstanceOf(SQLException.class)
                .hasMessageContaining("a credit application is written by its author");
        assertThat(applications(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesToClaimAnAllocationOfARegistrationAfterwards() throws SQLException {
        Pay pay = payer();
        PaymentDetail payment = cashPayment(pay, "1380.00");
        UUID allocation = firstId(pay.institution(), "select id from payments_payment_allocation where institution_id = ? "
                + "and payment_id = ?", pay.institution(), payment.id());
        UUID application = UUID.randomUUID();

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                exec(c, "select set_config('app.actor_id', ?, true)", pay.cashier().accountId().toString());
                exec(c, "insert into payments_credit_application (institution_id, id, student_id, currency, amount, applied_by, "
                        + "request_key, request_hash) values (?, ?, ?, 'HNL', 880, ?, 'raw-3', ?)", pay.institution(),
                        application, pay.student(0), pay.cashier().accountId(), "b".repeat(64));
                exec(c, "insert into payments_credit_application_line (institution_id, application_id, allocation_id, "
                        + "position) values (?, ?, ?, 1)", pay.institution(), application, allocation);
                c.commit();
            }
        }).as("an allocation that this transaction did not create").isInstanceOf(SQLException.class)
                .hasMessageContaining("an application links only allocations created in its own transaction");
        assertThat(applications(pay)).isZero();
    }

    @Test
    void theDatabaseChecksTheSumAgainForALineAddedAfterTheCheckWasRunEarly() throws SQLException {
        Pay pay = seedPayments(1, "800.00", "10");
        List<UUID> payments = List.of(cashPayment(pay, "3000.00").id(), cashPayment(pay, "100.00").id());
        accrue(pay.env(), "mar", MARCH);
        List<UUID> charges = chargeIds(pay);
        UUID march = charges.get(charges.size() - 1);
        UUID application = UUID.randomUUID();

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                exec(c, "select set_config('app.actor_id', ?, true)", pay.cashier().accountId().toString());
                exec(c, "insert into payments_credit_application (institution_id, id, student_id, currency, amount, applied_by, "
                        + "request_key, request_hash) values (?, ?, ?, 'HNL', 100, ?, 'raw-4', ?)", pay.institution(),
                        application, pay.student(0), pay.cashier().accountId(), "c".repeat(64));
                for (int position = 1; position <= 2; position++) {
                    UUID allocation = UUID.randomUUID();
                    exec(c, "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) "
                            + "values (?, ?, ?, ?, ?, 'HNL')", pay.institution(), allocation, payments.get(position - 1), march,
                            new java.math.BigDecimal(position == 1 ? "100" : "50"));
                    exec(c, "insert into payments_credit_application_line (institution_id, application_id, allocation_id, "
                            + "position) values (?, ?, ?, ?)", pay.institution(), application, allocation, position);
                    if (position == 1) exec(c, "set constraints payments_credit_application_is_whole_trg immediate");
                }
                c.commit();
            }
        }).as("a line added after the check ran early is checked again at commit").isInstanceOf(SQLException.class)
                .hasMessageContaining("a credit application is the sum of the allocations linked to it");
        assertThat(applications(pay)).isZero();
    }

    @Test
    void theDatabaseRefusesALineAddedToAnApplicationOfAnEarlierTransaction() throws SQLException {
        Pay pay = seedPayments(1, "800.00", "10");
        PaymentDetail payment = cashPayment(pay, "3000.00");
        accrueFebruary(pay.env(), "feb");
        CreditApplicationView earlier = apply(pay, "k-1");
        accrue(pay.env(), "mar", MARCH);
        List<UUID> charges = chargeIds(pay);
        UUID march = charges.get(charges.size() - 1);

        assertThatThrownBy(() -> {
            try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
                exec(c, "select set_config('app.actor_id', ?, true)", pay.cashier().accountId().toString());
                UUID allocation = UUID.randomUUID();
                exec(c, "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) "
                        + "values (?, ?, ?, ?, 100, 'HNL')", pay.institution(), allocation, payment.id(), march);
                exec(c, "insert into payments_credit_application_line (institution_id, application_id, allocation_id, "
                        + "position) values (?, ?, ?, 2)", pay.institution(), earlier.id(), allocation);
                c.commit();
            }
        }).as("an application is whole when it commits and gains no line afterwards")
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("a line is added only in the transaction of its application");
        assertThat(count(pay, "select count(*) from payments_credit_application_line where institution_id = ?"))
                .isEqualTo(1);
    }

    private void ownerExecAs(Pay pay, UUID actor, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, "select set_config('app.actor_id', ?, true)", actor.toString());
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
}
