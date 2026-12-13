package com.confia.payments.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The credit balance of a student and how it is applied (docs/cortes/payments-credit-apply.md), on {@link Money} and without a
 * database: what is available per payment, that the payments give oldest first, that the charges receive in the order of
 * {@link AllocationPlan}, that nothing exceeds a charge or a payment, and the cases that apply nothing.
 */
class CreditApplicationPlanTest {

    private static final CurrencyCode HNL = CurrencyCode.HNL;
    private static final Instant T0 = Instant.parse("2027-01-01T10:00:00Z");

    private static Money hnl(String amount) {
        return Money.of(amount, HNL);
    }

    private static CreditSource source(String receivedOn, Instant registeredAt, String amount, String allocated) {
        return new CreditSource(UUID.randomUUID(), LocalDate.parse(receivedOn), registeredAt, hnl(amount), hnl(allocated),
                Set.of());
    }

    private static CreditSource source(String receivedOn, String amount, String allocated) {
        return source(receivedOn, T0, amount, allocated);
    }

    private static OpenCharge charge(String due, String total, String allocated) {
        return new OpenCharge(UUID.randomUUID(), UUID.randomUUID(), "MENS", LocalDate.parse(due.substring(0, 8) + "01"),
                LocalDate.parse(due), hnl(total), hnl(allocated));
    }

    // --- What is available ---

    @Test
    void whatIsAvailableIsWhatTheAllocationsLeftOfEachPayment() {
        CreditSource source = source("2027-01-05", "1500.00", "1000.00");

        assertThat(source.remaining()).isEqualTo(hnl("500.00"));
    }

    @Test
    void aPaymentFullyAllocatedGivesNothing() {
        assertThat(source("2027-01-05", "1000.00", "1000.00").remaining().isZero()).isTrue();
    }

    @Test
    void aSourceThatAllocatedMoreThanItsAmountIsRefused() {
        assertThatThrownBy(() -> source("2027-01-05", "1000.00", "1000.01")).isInstanceOf(InvalidPaymentsValueException.class);
    }

    @Test
    void theCreditIsTheSumOfWhatEachPaymentLeft() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL,
                List.of(source("2027-01-05", "1500.00", "1000.00"), source("2027-01-06", "300.00", "100.00"),
                        source("2027-01-07", "50.00", "50.00")),
                List.of());

        assertThat(plan.available()).isEqualTo(hnl("700.00"));
    }

    // --- The acceptance example of the cut ---

    @Test
    void theAcceptanceExampleAppliesThe500ToTheNewChargeAndLeavesItWith300Owed() {
        // L 1,500.00 paid on a charge of L 1,000.00 (500 left over); then a charge of L 800.00 appears.
        CreditSource payment = source("2027-01-05", "1500.00", "1000.00");
        OpenCharge settled = charge("2027-01-10", "1000.00", "1000.00");
        OpenCharge fresh = charge("2027-02-10", "800.00", "0");

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(payment), List.of(settled, fresh));

        assertThat(plan.lines()).hasSize(1);
        assertThat(plan.lines().get(0).paymentId()).isEqualTo(payment.paymentId());
        assertThat(plan.lines().get(0).chargeId()).isEqualTo(fresh.chargeId());
        assertThat(plan.lines().get(0).amount()).isEqualTo(hnl("500.00"));
        assertThat(plan.applied()).isEqualTo(hnl("500.00"));
        assertThat(plan.remaining().isZero()).isTrue();
    }

    // --- More credit than debt, more debt than credit ---

    @Test
    void moreCreditThanDebtAppliesWhatFitsAndTheRestStaysAsCredit() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "1500.00", "0")),
                List.of(charge("2027-02-10", "800.00", "0")));

        assertThat(plan.applied()).isEqualTo(hnl("800.00"));
        assertThat(plan.available()).isEqualTo(hnl("1500.00"));
        assertThat(plan.remaining()).isEqualTo(hnl("700.00"));
    }

    @Test
    void moreDebtThanCreditAppliesAllTheCreditAndLeavesTheChargePartlyOpen() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "500.00", "0")),
                List.of(charge("2027-02-10", "800.00", "0")));

        assertThat(plan.applied()).isEqualTo(hnl("500.00"));
        assertThat(plan.remaining().isZero()).isTrue();
        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::amount).containsExactly(hnl("500.00"));
    }

    @Test
    void whatPaymentsAndAdjustmentsAlreadyCoveredIsNotOwedAgain() {
        OpenCharge adjusted = new OpenCharge(UUID.randomUUID(), UUID.randomUUID(), "MENS", LocalDate.parse("2027-02-01"),
                LocalDate.parse("2027-02-10"), hnl("800.00"), hnl("100.00"), hnl("200.00"));

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "1000.00", "0")),
                List.of(adjusted));

        assertThat(plan.applied()).as("800 total - 100 paid - 200 adjusted").isEqualTo(hnl("500.00"));
    }

    // --- Nothing to apply ---

    @Test
    void noCreditAppliesNothing() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "1000.00", "1000.00")),
                List.of(charge("2027-02-10", "800.00", "0")));

        assertThat(plan.lines()).isEmpty();
        assertThat(plan.applied().isZero()).isTrue();
        assertThat(plan.available().isZero()).isTrue();
    }

    @Test
    void noPaymentsAtAllAppliesNothing() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(), List.of(charge("2027-02-10", "800.00", "0")));

        assertThat(plan.lines()).isEmpty();
        assertThat(plan.available().isZero()).isTrue();
    }

    @Test
    void noOpenChargeAppliesNothingAndTheCreditStays() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "500.00", "0")),
                List.of(charge("2027-02-10", "800.00", "800.00")));

        assertThat(plan.lines()).isEmpty();
        assertThat(plan.available()).isEqualTo(hnl("500.00"));
        assertThat(plan.remaining()).isEqualTo(hnl("500.00"));
    }

    @Test
    void aRequestThatAppliesNothingIsRefused() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(), List.of());

        assertThatThrownBy(() -> CreditApplication.of(UUID.randomUUID(), UUID.randomUUID(), plan, UUID.randomUUID(), T0, "k",
                "a".repeat(64))).isInstanceOf(NothingToApplyException.class);
    }

    // --- Order ---

    @Test
    void thePaymentsGiveOldestFirstByReceivedOnThenRegisteredAtThenId() {
        CreditSource late = source("2027-01-09", T0, "100.00", "0");
        CreditSource early = source("2027-01-05", T0.plusSeconds(60), "100.00", "0");
        CreditSource earlyButRegisteredFirst = source("2027-01-05", T0, "100.00", "0");

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(late, early, earlyButRegisteredFirst),
                List.of(charge("2027-02-10", "250.00", "0")));

        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::paymentId)
                .containsExactly(earlyButRegisteredFirst.paymentId(), early.paymentId(), late.paymentId());
        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::amount)
                .containsExactly(hnl("100.00"), hnl("100.00"), hnl("50.00"));
    }

    @Test
    void theIdentifierBreaksATieOfDateAndRegistrationSoThePlanIsAlwaysTheSame() {
        CreditSource a = new CreditSource(new UUID(0, 1), LocalDate.parse("2027-01-05"), T0, hnl("100.00"), hnl("0"), Set.of());
        CreditSource b = new CreditSource(new UUID(0, 2), LocalDate.parse("2027-01-05"), T0, hnl("100.00"), hnl("0"), Set.of());

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(b, a), List.of(charge("2027-02-10", "150.00", "0")));

        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::paymentId).containsExactly(a.paymentId(), b.paymentId());
    }

    @Test
    void theChargesReceiveInTheOrderOfTheAllocationPlan() {
        OpenCharge march = charge("2027-03-10", "300.00", "0");
        OpenCharge february = charge("2027-02-10", "300.00", "0");

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "400.00", "0")),
                List.of(march, february));

        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::chargeId)
                .containsExactly(february.chargeId(), march.chargeId());
        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::amount).containsExactly(hnl("300.00"), hnl("100.00"));
    }

    @Test
    void severalPaymentsSpreadOverSeveralChargesWithoutExceedingAnyOfThem() {
        CreditSource first = source("2027-01-05", "300.00", "0");
        CreditSource second = source("2027-01-06", "300.00", "0");
        OpenCharge february = charge("2027-02-10", "400.00", "0");
        OpenCharge march = charge("2027-03-10", "400.00", "0");

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(second, first), List.of(march, february));

        assertThat(plan.lines()).extracting(l -> l.paymentId() + ":" + l.chargeId() + ":" + l.amount().toPlainString())
                .containsExactly(first.paymentId() + ":" + february.chargeId() + ":300.0000",
                        second.paymentId() + ":" + february.chargeId() + ":100.0000",
                        second.paymentId() + ":" + march.chargeId() + ":200.0000");
        assertThat(plan.applied()).isEqualTo(hnl("600.00"));
        assertThat(plan.remaining().isZero()).isTrue();
    }

    @Test
    void aPaymentIsNeverAppliedTwiceToTheSameCharge() {
        // The database keeps one allocation per payment and charge: a pair that exists is skipped and the next charge is served.
        UUID served = UUID.randomUUID();
        CreditSource payment = new CreditSource(UUID.randomUUID(), LocalDate.parse("2027-01-05"), T0, hnl("500.00"),
                hnl("100.00"), Set.of(served));
        OpenCharge alreadyServed = new OpenCharge(served, UUID.randomUUID(), "MENS", LocalDate.parse("2027-02-01"),
                LocalDate.parse("2027-02-10"), hnl("300.00"), hnl("100.00"));
        OpenCharge next = charge("2027-03-10", "300.00", "0");

        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(payment), List.of(alreadyServed, next));

        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::chargeId).containsExactly(next.chargeId());
        assertThat(plan.applied()).isEqualTo(hnl("300.00"));
        assertThat(plan.remaining()).isEqualTo(hnl("100.00"));
    }

    // --- Currencies ---

    @Test
    void aPaymentInAnotherCurrencyIsRefused() {
        CreditSource usd = new CreditSource(UUID.randomUUID(), LocalDate.parse("2027-01-05"), T0,
                Money.of("100.00", CurrencyCode.USD), Money.zero(CurrencyCode.USD), Set.of());

        assertThatThrownBy(() -> CreditApplicationPlan.of(HNL, List.of(usd), List.of())).isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void aChargeInAnotherCurrencyIsRefused() {
        OpenCharge usd = new OpenCharge(UUID.randomUUID(), UUID.randomUUID(), "MENS", LocalDate.parse("2027-02-01"),
                LocalDate.parse("2027-02-10"), Money.of("100.00", CurrencyCode.USD), Money.zero(CurrencyCode.USD));

        assertThatThrownBy(() -> CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "100.00", "0")), List.of(usd)))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void eachCurrencyHasItsOwnPlanAndNeverMixesWithTheOther() {
        Money usd = Money.of("100.00", CurrencyCode.USD);
        CreditSource dollars = new CreditSource(UUID.randomUUID(), LocalDate.parse("2027-01-05"), T0, usd,
                Money.zero(CurrencyCode.USD), Set.of());
        OpenCharge dollarCharge = new OpenCharge(UUID.randomUUID(), UUID.randomUUID(), "MENS", LocalDate.parse("2027-02-01"),
                LocalDate.parse("2027-02-10"), Money.of("80.00", CurrencyCode.USD), Money.zero(CurrencyCode.USD));

        CreditApplicationPlan inDollars = CreditApplicationPlan.of(CurrencyCode.USD, List.of(dollars), List.of(dollarCharge));
        CreditApplicationPlan inLempiras = CreditApplicationPlan.of(HNL, List.of(), List.of());

        assertThat(inDollars.applied()).isEqualTo(Money.of("80.00", CurrencyCode.USD));
        assertThat(inDollars.remaining()).isEqualTo(Money.of("20.00", CurrencyCode.USD));
        assertThat(inLempiras.available()).isEqualTo(Money.zero(HNL));
    }

    // --- Rounding ---

    @Test
    void centsAreKeptExactlyAndNothingIsRoundedAway() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "100.10", "0.05")),
                List.of(charge("2027-02-10", "0.03", "0"), charge("2027-03-10", "99.99", "0")));

        assertThat(plan.applied()).isEqualTo(hnl("100.02"));
        assertThat(plan.remaining()).isEqualTo(hnl("0.03"));
        assertThat(plan.lines()).extracting(CreditApplicationPlan.Line::amount).containsExactly(hnl("0.03"), hnl("99.99"));
    }

    // --- The application record ---

    @Test
    void theMomentOfAnApplicationIsKeptInMicrosecondsLikeTheDatabaseDoes() {
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(source("2027-01-05", "100.00", "0")),
                List.of(charge("2027-02-10", "80.00", "0")));

        CreditApplication application = CreditApplication.of(UUID.randomUUID(), UUID.randomUUID(), plan, UUID.randomUUID(),
                Instant.parse("2027-01-01T10:00:00.123456789Z"), "k", "a".repeat(64));

        assertThat(application.appliedAt()).isEqualTo(Instant.parse("2027-01-01T10:00:00.123456Z"));
        assertThat(application.allocations().get(0).allocatedAt()).isEqualTo(application.appliedAt());
    }

    @Test
    void anApplicationIsTheSumOfItsLinesWithOneAllocationEach() {
        CreditSource payment = source("2027-01-05", "1500.00", "1000.00");
        OpenCharge fresh = charge("2027-02-10", "800.00", "0");
        CreditApplicationPlan plan = CreditApplicationPlan.of(HNL, List.of(payment), List.of(fresh));
        UUID student = UUID.randomUUID();
        UUID by = UUID.randomUUID();

        CreditApplication application = CreditApplication.of(UUID.randomUUID(), student, plan, by, T0, "key-1", "b".repeat(64));

        assertThat(application.studentId()).isEqualTo(student);
        assertThat(application.amount()).isEqualTo(hnl("500.00"));
        assertThat(application.appliedBy()).isEqualTo(by);
        assertThat(application.lines()).hasSize(1);
        CreditApplication.Line line = application.lines().get(0);
        assertThat(line.allocationId()).isNotNull();
        assertThat(line.paymentId()).isEqualTo(payment.paymentId());
        assertThat(line.chargeId()).isEqualTo(fresh.chargeId());
        assertThat(application.allocations()).singleElement().satisfies(allocation -> {
            assertThat(allocation.id()).isEqualTo(line.allocationId());
            assertThat(allocation.paymentId()).isEqualTo(payment.paymentId());
            assertThat(allocation.amount()).isEqualTo(hnl("500.00"));
            assertThat(allocation.allocatedAt()).isEqualTo(T0);
        });
        assertThat(application.answers("b".repeat(64))).isTrue();
        assertThat(application.answers("c".repeat(64))).isFalse();
    }
}
