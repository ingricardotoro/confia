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
 * How an amount of the credit of a student is reserved for a refund (docs/cortes/payments-credit-refund.md), on {@link Money} and
 * without a database: the amount is covered exactly, the payments give oldest first, nothing exceeds what a payment has left after
 * its allocations and the refunds that already hold part of it, and every case that cannot cover the amount has no plan.
 */
class CreditRefundPlanTest {

    private static final CurrencyCode HNL = CurrencyCode.HNL;
    private static final Instant T0 = Instant.parse("2027-01-01T10:00:00Z");

    private static Money hnl(String amount) {
        return Money.of(amount, HNL);
    }

    private static CreditSource source(String receivedOn, String amount, String allocated, String reserved) {
        return new CreditSource(UUID.randomUUID(), LocalDate.parse(receivedOn), T0, hnl(amount), hnl(allocated), hnl(reserved),
                Set.of());
    }

    private static Money sum(List<CreditRefundLine> lines) {
        Money total = Money.zero(HNL);
        for (CreditRefundLine line : lines) {
            total = total.add(line.amount());
        }
        return total;
    }

    @Test
    void theAcceptanceExampleReserves300OfThe500() {
        CreditSource payment = source("2027-01-05", "1300.00", "800.00", "0");

        CreditRefundPlan plan = CreditRefundPlan.of(hnl("300.00"), List.of(payment));

        assertThat(plan.available()).isEqualTo(hnl("500.00"));
        assertThat(plan.amount()).isEqualTo(hnl("300.00"));
        assertThat(plan.lines()).singleElement().satisfies(line -> {
            assertThat(line.paymentId()).isEqualTo(payment.paymentId());
            assertThat(line.amount()).isEqualTo(hnl("300.00"));
        });
    }

    @Test
    void thePaymentsGiveOldestFirstAndTheLastOneGivesOnlyWhatIsLeftToPlace() {
        CreditSource newest = source("2027-03-01", "400.00", "0", "0");
        CreditSource oldest = source("2027-01-05", "100.00", "0", "0");
        CreditSource middle = source("2027-02-01", "200.00", "50.00", "0");

        CreditRefundPlan plan = CreditRefundPlan.of(hnl("300.00"), List.of(newest, oldest, middle));

        assertThat(plan.lines()).extracting(CreditRefundLine::paymentId)
                .containsExactly(oldest.paymentId(), middle.paymentId(), newest.paymentId());
        assertThat(plan.lines()).extracting(CreditRefundLine::amount)
                .containsExactly(hnl("100.00"), hnl("150.00"), hnl("50.00"));
        assertThat(sum(plan.lines())).isEqualTo(hnl("300.00"));
    }

    @Test
    void whatAnotherRefundAlreadyHoldsIsNotAvailableAgain() {
        CreditSource held = source("2027-01-05", "500.00", "0", "300.00");

        assertThat(held.remaining()).isEqualTo(hnl("200.00"));
        assertThat(CreditRefundPlan.of(hnl("200.00"), List.of(held)).lines()).singleElement()
                .extracting(CreditRefundLine::amount).isEqualTo(hnl("200.00"));
        assertThatThrownBy(() -> CreditRefundPlan.of(hnl("200.01"), List.of(held)))
                .isInstanceOf(RefundExceedsAvailableException.class);
    }

    @Test
    void aPaymentWithNothingLeftIsSkippedAndTheNextOneGives() {
        CreditSource spent = source("2027-01-05", "100.00", "40.00", "60.00");
        CreditSource open = source("2027-02-05", "100.00", "0", "0");

        CreditRefundPlan plan = CreditRefundPlan.of(hnl("10.00"), List.of(spent, open));

        assertThat(plan.lines()).singleElement().extracting(CreditRefundLine::paymentId).isEqualTo(open.paymentId());
    }

    @Test
    void exactlyTheWholeCreditIsAllowedAndOneCentMoreIsRefused() {
        CreditSource a = source("2027-01-05", "100.00", "0", "0");
        CreditSource b = source("2027-01-06", "50.50", "0.50", "0");

        CreditRefundPlan plan = CreditRefundPlan.of(hnl("150.00"), List.of(a, b));

        assertThat(plan.available()).isEqualTo(hnl("150.00"));
        assertThat(sum(plan.lines())).isEqualTo(hnl("150.00"));
        assertThatThrownBy(() -> CreditRefundPlan.of(hnl("150.01"), List.of(a, b)))
                .isInstanceOf(RefundExceedsAvailableException.class);
    }

    @Test
    void theAmountMustBePositive() {
        CreditSource payment = source("2027-01-05", "100.00", "0", "0");

        assertThatThrownBy(() -> CreditRefundPlan.of(hnl("0.00"), List.of(payment)))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> CreditRefundPlan.of(hnl("-1.00"), List.of(payment)))
                .isInstanceOf(InvalidPaymentsValueException.class);
    }

    @Test
    void noCreditMeansNoPlan() {
        assertThatThrownBy(() -> CreditRefundPlan.of(hnl("1.00"), List.of()))
                .isInstanceOf(RefundExceedsAvailableException.class);
    }

    @Test
    void aPaymentInAnotherCurrencyIsRefused() {
        CreditSource dollars = new CreditSource(UUID.randomUUID(), LocalDate.parse("2027-01-05"), T0,
                Money.of("100.00", CurrencyCode.USD), Money.of("0", CurrencyCode.USD), Set.of());

        assertThatThrownBy(() -> CreditRefundPlan.of(hnl("1.00"), List.of(dollars)))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void theAllocationsAndTheReservationNeverExceedThePayment() {
        assertThatThrownBy(() -> source("2027-01-05", "100.00", "60.00", "40.01"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> source("2027-01-05", "100.00", "0", "-0.01"))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(source("2027-01-05", "100.00", "60.00", "40.00").remaining().isZero()).isTrue();
    }

    @Test
    void aLineIsPositive() {
        assertThatThrownBy(() -> new CreditRefundLine(UUID.randomUUID(), hnl("0.00")))
                .isInstanceOf(InvalidPaymentsValueException.class);
    }
}
