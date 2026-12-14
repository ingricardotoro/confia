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
 * How an amount of the credit of a student pays the debt of a sibling (docs/cortes/payments-credit-transfer.md), on {@link Money} and
 * without a database: the amount is covered exactly, the payments give oldest first, the charges receive in the order of {@link
 * AllocationPlan}, nothing exceeds a charge or a payment, and every case that cannot cover the amount has no plan.
 */
class CreditTransferPlanTest {

    private static final CurrencyCode HNL = CurrencyCode.HNL;
    private static final Instant T0 = Instant.parse("2027-01-01T10:00:00Z");

    private static Money hnl(String amount) {
        return Money.of(amount, HNL);
    }

    private static CreditSource source(String receivedOn, String amount, String allocated) {
        return new CreditSource(UUID.randomUUID(), LocalDate.parse(receivedOn), T0, hnl(amount), hnl(allocated), Set.of());
    }

    private static OpenCharge charge(String due, String total, String allocated) {
        return new OpenCharge(UUID.randomUUID(), UUID.randomUUID(), "MENS", LocalDate.parse(due.substring(0, 8) + "01"),
                LocalDate.parse(due), hnl(total), hnl(allocated));
    }

    private static Money sum(List<CreditTransferPlan.Line> lines) {
        Money total = Money.zero(HNL);
        for (CreditTransferPlan.Line line : lines) {
            total = total.add(line.amount());
        }
        return total;
    }

    // --- The acceptance example of the cut ---

    @Test
    void theAcceptanceExampleTransfers300OfThe500ToTheChargeOf800() {
        CreditSource payment = source("2027-01-05", "1300.00", "800.00");
        OpenCharge siblings = charge("2027-02-10", "800.00", "0");

        CreditTransferPlan plan = CreditTransferPlan.of(hnl("300.00"), List.of(payment), List.of(siblings));

        assertThat(plan.available()).isEqualTo(hnl("500.00"));
        assertThat(plan.debt()).isEqualTo(hnl("800.00"));
        assertThat(plan.amount()).isEqualTo(hnl("300.00"));
        assertThat(plan.lines()).singleElement().satisfies(line -> {
            assertThat(line.paymentId()).isEqualTo(payment.paymentId());
            assertThat(line.chargeId()).isEqualTo(siblings.chargeId());
            assertThat(line.amount()).isEqualTo(hnl("300.00"));
        });
    }

    // --- Exactly the amount, partial or total ---

    @Test
    void theWholeCreditCanBeTransferredWhenTheSiblingOwesAtLeastThatMuch() {
        CreditSource payment = source("2027-01-05", "500.00", "0");

        CreditTransferPlan plan = CreditTransferPlan.of(hnl("500.00"), List.of(payment), List.of(charge("2027-02-10", "800.00", "0")));

        assertThat(sum(plan.lines())).isEqualTo(hnl("500.00"));
    }

    @Test
    void aTransferOfOneCentIsExact() {
        CreditTransferPlan plan = CreditTransferPlan.of(hnl("0.01"), List.of(source("2027-01-05", "10.00", "0")),
                List.of(charge("2027-02-10", "10.00", "0")));

        assertThat(sum(plan.lines())).isEqualTo(hnl("0.01"));
    }

    @Test
    void theSiblingNeverGetsMoreThanItOwesOnACharge() {
        OpenCharge partlyPaid = charge("2027-02-10", "800.00", "650.00");

        CreditTransferPlan plan = CreditTransferPlan.of(hnl("150.00"), List.of(source("2027-01-05", "500.00", "0")),
                List.of(partlyPaid));

        assertThat(plan.lines()).singleElement().satisfies(line -> assertThat(line.amount()).isEqualTo(hnl("150.00")));
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("150.01"), List.of(source("2027-01-05", "500.00", "0")),
                List.of(partlyPaid))).isInstanceOf(TransferExceedsAvailableException.class);
    }

    // --- Order ---

    @Test
    void thePaymentsGiveOldestFirstAndTheChargesReceiveInTheOrderOfARegistration() {
        CreditSource older = source("2027-01-05", "100.00", "0");
        CreditSource newer = source("2027-01-09", "300.00", "0");
        OpenCharge first = charge("2027-02-10", "150.00", "0");
        OpenCharge second = charge("2027-03-10", "500.00", "0");

        CreditTransferPlan plan = CreditTransferPlan.of(hnl("250.00"), List.of(newer, older), List.of(second, first));

        assertThat(plan.lines()).extracting(CreditTransferPlan.Line::paymentId, CreditTransferPlan.Line::chargeId,
                CreditTransferPlan.Line::amount).containsExactly(
                        org.assertj.core.groups.Tuple.tuple(older.paymentId(), first.chargeId(), hnl("100.00")),
                        org.assertj.core.groups.Tuple.tuple(newer.paymentId(), first.chargeId(), hnl("50.00")),
                        org.assertj.core.groups.Tuple.tuple(newer.paymentId(), second.chargeId(), hnl("100.00")));
    }

    @Test
    void aPaymentGivesAtMostWhatItHasLeftAndOnlyWhatIsAskedFromTheLastOne() {
        CreditSource half = source("2027-01-05", "1000.00", "900.00");
        CreditSource rest = source("2027-01-06", "400.00", "0");

        CreditTransferPlan plan = CreditTransferPlan.of(hnl("200.00"), List.of(half, rest),
                List.of(charge("2027-02-10", "500.00", "0")));

        assertThat(plan.lines()).extracting(CreditTransferPlan.Line::paymentId, CreditTransferPlan.Line::amount).containsExactly(
                org.assertj.core.groups.Tuple.tuple(half.paymentId(), hnl("100.00")),
                org.assertj.core.groups.Tuple.tuple(rest.paymentId(), hnl("100.00")));
    }

    @Test
    void aPaymentIsNeverAppliedTwiceToTheSameCharge() {
        OpenCharge only = charge("2027-02-10", "500.00", "100.00");
        CreditSource already = new CreditSource(UUID.randomUUID(), LocalDate.parse("2027-01-05"), T0, hnl("300.00"),
                hnl("100.00"), Set.of(only.chargeId()));

        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("100.00"), List.of(already), List.of(only)))
                .as("the pair already exists: the database keeps one allocation per payment and charge")
                .isInstanceOf(TransferExceedsAvailableException.class);
    }

    // --- Amounts that cannot be covered ---

    @Test
    void moreThanTheCreditOfTheSourceHasNoPlan() {
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("500.01"), List.of(source("2027-01-05", "500.00", "0")),
                List.of(charge("2027-02-10", "800.00", "0")))).isInstanceOf(TransferExceedsAvailableException.class);
    }

    @Test
    void moreThanTheSiblingOwesHasNoPlan() {
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("100.01"), List.of(source("2027-01-05", "500.00", "0")),
                List.of(charge("2027-02-10", "100.00", "0")))).isInstanceOf(TransferExceedsAvailableException.class);
    }

    @Test
    void aSiblingWithNoOpenChargeOrFullyPaidChargesOwesNothing() {
        List<CreditSource> credit = List.of(source("2027-01-05", "500.00", "0"));

        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("1.00"), credit, List.of()))
                .isInstanceOf(TransferExceedsAvailableException.class);
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("1.00"), credit, List.of(charge("2027-02-10", "100.00", "100.00"))))
                .isInstanceOf(TransferExceedsAvailableException.class);
    }

    @Test
    void aSourceWithNoCreditHasNoPlan() {
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("1.00"), List.of(source("2027-01-05", "500.00", "500.00")),
                List.of(charge("2027-02-10", "100.00", "0")))).isInstanceOf(TransferExceedsAvailableException.class);
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("1.00"), List.of(), List.of(charge("2027-02-10", "100.00", "0"))))
                .isInstanceOf(TransferExceedsAvailableException.class);
    }

    @Test
    void zeroAndNegativeAmountsAreRefused() {
        List<CreditSource> credit = List.of(source("2027-01-05", "500.00", "0"));
        List<OpenCharge> debt = List.of(charge("2027-02-10", "100.00", "0"));

        assertThatThrownBy(() -> CreditTransferPlan.of(Money.zero(HNL), credit, debt))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("-1.00"), credit, debt))
                .isInstanceOf(InvalidPaymentsValueException.class);
    }

    @Test
    void aPaymentOrAChargeInAnotherCurrencyIsRefused() {
        Money usd = Money.of("10.00", CurrencyCode.USD);
        OpenCharge inDollars = new OpenCharge(UUID.randomUUID(), UUID.randomUUID(), "MENS", LocalDate.parse("2027-02-01"),
                LocalDate.parse("2027-02-10"), usd, Money.zero(CurrencyCode.USD));
        CreditSource dollars = new CreditSource(UUID.randomUUID(), LocalDate.parse("2027-01-05"), T0, usd,
                Money.zero(CurrencyCode.USD), Set.of());

        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("1.00"), List.of(source("2027-01-05", "500.00", "0")),
                List.of(inDollars))).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> CreditTransferPlan.of(hnl("1.00"), List.of(dollars), List.of(charge("2027-02-10", "100.00", "0"))))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void theAllocationsAreOneForEachLineStampedWithTheMomentOfTheApproval() {
        CreditSource payment = source("2027-01-05", "500.00", "0");
        OpenCharge charge = charge("2027-02-10", "800.00", "0");
        Instant now = Instant.parse("2027-02-10T18:00:00Z");

        List<PaymentAllocation> allocations = CreditTransferPlan.of(hnl("300.00"), List.of(payment), List.of(charge))
                .allocations(now);

        assertThat(allocations).singleElement().satisfies(allocation -> {
            assertThat(allocation.paymentId()).isEqualTo(payment.paymentId());
            assertThat(allocation.chargeId()).isEqualTo(charge.chargeId());
            assertThat(allocation.amount()).isEqualTo(hnl("300.00"));
            assertThat(allocation.allocatedAt()).isEqualTo(now);
        });
    }
}
