package com.confia.collections.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The late fee of the overdue charges of a student (docs/cortes/collections-dunning-rules.md, S1 to S4; INV-49 to INV-54): the
 * base, the days late and the end of the grace, the fixed fee and the percentage, the cap, the single rounding, the exemption, the
 * other currency, and the cases that are not listed. Amounts and people are fictional.
 */
class LateFeeCalculationTest {

    private static final Instant T0 = Instant.parse("2027-01-04T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 4);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID SCHOLARSHIP = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID OTHER_SCHOLARSHIP = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final LocalDate DUE = LocalDate.of(2027, 2, 5);

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static DunningRule fixedRule(int grace, String fee, String cap) {
        return DunningRule.register(UUID.randomUUID(), grace, "fixed", fee, null, cap, "HNL", List.of(SCHOLARSHIP), TODAY,
                REGISTRANT, TODAY, T0);
    }

    private static DunningRule percentageRule(int grace, String percentage, String cap) {
        return DunningRule.register(UUID.randomUUID(), grace, "percentage", null, percentage, cap, "HNL", List.of(SCHOLARSHIP),
                TODAY, REGISTRANT, TODAY, T0);
    }

    private static ChargeBalance charge(LocalDate due, String total, String paid) {
        return new ChargeBalance(UUID.randomUUID(), "MENS", due, hnl(total), hnl(paid), hnl("0"));
    }

    private static LateFeeLine line(DunningRule rule, ChargeBalance charge, LocalDate cutoff) {
        return LateFeeCalculation.line(rule, charge, cutoff, Set.of());
    }

    // --- The grace ---

    @Test
    void noFeeUntilTheGraceIsOverAndTheFeeStartsTheDayAfterItsLastDay() {
        DunningRule rule = fixedRule(5, "50", "200");
        ChargeBalance charge = charge(DUE, "1000.00", "0");

        LateFeeLine onLastGraceDay = line(rule, charge, DUE.plusDays(5));
        LateFeeLine theDayAfter = line(rule, charge, DUE.plusDays(6));

        assertThat(onLastGraceDay.status()).isEqualTo(LateFeeStatus.IN_GRACE);
        assertThat(onLastGraceDay.daysLate()).isEqualTo(5);
        assertThat(onLastGraceDay.graceEndsOn()).isEqualTo(DUE.plusDays(5));
        assertThat(onLastGraceDay.fee()).isEqualTo(hnl("0"));
        assertThat(onLastGraceDay.rawFee()).isNull();
        assertThat(theDayAfter.status()).isEqualTo(LateFeeStatus.FEE);
        assertThat(theDayAfter.daysLate()).isEqualTo(6);
        assertThat(theDayAfter.fee()).isEqualTo(hnl("50.00"));
    }

    @Test
    void withNoGraceTheFeeStartsTheDayAfterTheDueDateAndNeverOnIt() {
        DunningRule rule = fixedRule(0, "50", "200");
        ChargeBalance charge = charge(DUE, "1000.00", "0");

        assertThat(line(rule, charge, DUE).status()).as("due today is not overdue").isEqualTo(LateFeeStatus.NOT_OVERDUE);
        assertThat(line(rule, charge, DUE.minusDays(3)).status()).isEqualTo(LateFeeStatus.NOT_OVERDUE);
        assertThat(line(rule, charge, DUE.minusDays(3)).daysLate()).isZero();
        assertThat(line(rule, charge, DUE.plusDays(1)).status()).isEqualTo(LateFeeStatus.FEE);
        assertThat(line(rule, charge, DUE.plusDays(1)).daysLate()).isEqualTo(1);
    }

    @Test
    void theDaysAreCalendarDaysAcrossAMonthEndAndALeapYear() {
        DunningRule rule = fixedRule(1, "50", "200");
        ChargeBalance february = charge(LocalDate.of(2028, 2, 28), "100.00", "0");

        assertThat(line(rule, february, LocalDate.of(2028, 2, 29)).status()).isEqualTo(LateFeeStatus.IN_GRACE);
        assertThat(line(rule, february, LocalDate.of(2028, 2, 29)).daysLate()).isEqualTo(1);
        assertThat(line(rule, february, LocalDate.of(2028, 3, 1)).status()).isEqualTo(LateFeeStatus.FEE);
        assertThat(line(rule, february, LocalDate.of(2028, 3, 1)).daysLate()).as("29 February exists in 2028").isEqualTo(2);
        assertThat(line(rule, february, LocalDate.of(2028, 3, 1)).graceEndsOn()).isEqualTo(LocalDate.of(2028, 2, 29));
        ChargeBalance december = charge(LocalDate.of(2026, 12, 31), "100.00", "0");
        assertThat(line(rule, december, LocalDate.of(2027, 1, 2)).daysLate()).isEqualTo(2);
        assertThat(line(rule, december, LocalDate.of(2027, 1, 2)).graceEndsOn()).isEqualTo(LocalDate.of(2027, 1, 1));
    }

    // --- The base: the pending balance of the charge (S1) ---

    @Test
    void theBaseIsWhatIsPendingAfterPartialPaymentsAndAdjustments() {
        DunningRule rule = percentageRule(0, "10", "1000");
        ChargeBalance charge = new ChargeBalance(UUID.randomUUID(), "MENS", DUE, hnl("1000.00"), hnl("300.00"), hnl("100.00"));

        LateFeeLine line = line(rule, charge, DUE.plusDays(1));

        assertThat(line.base()).isEqualTo(hnl("600.00"));
        assertThat(line.fee()).isEqualTo(hnl("60.00"));
    }

    @Test
    void aChargeWithNothingPendingOrMoreThanPaidHasNoFeeAndIsNotListed() {
        DunningRule rule = fixedRule(0, "50", "200");
        ChargeBalance paid = charge(DUE, "1000.00", "1000.00");
        ChargeBalance overpaid = new ChargeBalance(UUID.randomUUID(), "MENS", DUE, hnl("1000.00"), hnl("900.00"), hnl("200.00"));
        ChargeBalance owing = charge(DUE, "1000.00", "999.99");

        assertThat(line(rule, paid, DUE.plusDays(9)).status()).isEqualTo(LateFeeStatus.NO_BALANCE);
        assertThat(line(rule, paid, DUE.plusDays(9)).fee()).isEqualTo(hnl("0"));
        assertThat(overpaid.pending()).as("never negative").isEqualTo(hnl("0"));
        assertThat(line(rule, overpaid, DUE.plusDays(9)).status()).isEqualTo(LateFeeStatus.NO_BALANCE);
        assertThat(line(rule, owing, DUE.plusDays(9)).base()).isEqualTo(hnl("0.01"));
        assertThat(line(rule, owing, DUE.plusDays(9)).status()).isEqualTo(LateFeeStatus.FEE);

        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, DUE.plusDays(9), List.of(paid, overpaid, owing),
                Set.of());
        assertThat(simulation.lines()).extracting(LateFeeLine::chargeId).containsExactly(owing.chargeId());
    }

    @Test
    void eachChargeGetsItsOwnFeeAndNotOneOverTheWholeAccount() {
        DunningRule rule = fixedRule(0, "50", "200");
        ChargeBalance first = charge(DUE, "500.00", "0");
        ChargeBalance second = charge(DUE.plusDays(30), "500.00", "0");
        ChargeBalance notYet = charge(DUE.plusDays(60), "500.00", "0");

        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, DUE.plusDays(40), List.of(second, notYet, first), Set.of());

        assertThat(simulation.lines()).extracting(LateFeeLine::chargeId).as("oldest due date first, the one not due is not listed")
                .containsExactly(first.chargeId(), second.chargeId());
        assertThat(simulation.lines()).extracting(LateFeeLine::fee).containsExactly(hnl("50.00"), hnl("50.00"));
        assertThat(simulation.totalFee()).isEqualTo(hnl("100.00"));
    }

    @Test
    void thereIsNoLateFeeOverALateFeeBecauseTheBaseIsNeverAFee() {
        DunningRule rule = percentageRule(0, "10", "1000");
        ChargeBalance charge = charge(DUE, "1000.00", "0");

        LateFeeLine first = line(rule, charge, DUE.plusDays(30));
        LateFeeLine later = line(rule, charge, DUE.plusDays(60));

        assertThat(first.base()).isEqualTo(hnl("1000.00"));
        assertThat(later.base()).isEqualTo(hnl("1000.00"));
        assertThat(later.fee()).as("a single application when the grace ends, not one per period").isEqualTo(first.fee());
    }

    // --- The fee: fixed, percentage, cap (S2) and the single rounding (S3) ---

    @Test
    void aPercentageFeeIsTheBaseTimesThePercentageAtFourDecimalsAndRoundedOnceToCents() {
        DunningRule rule = percentageRule(0, "5", "1000");

        LateFeeLine line = line(rule, charge(DUE, "100.50", "0"), DUE.plusDays(1));

        assertThat(line.rawFee()).isEqualTo(Money.of("5.0250", CurrencyCode.HNL));
        assertThat(line.rawFee().toPlainString()).isEqualTo("5.0250");
        assertThat(line.fee()).as("5.025 rounds half up to 5.03").isEqualTo(hnl("5.03"));
        assertThat(line.capApplied()).isFalse();
    }

    @Test
    void theRoundingIsHalfUpAtTheHalfCentAndDownJustBelowIt() {
        DunningRule rule = percentageRule(0, "1", "1000");

        assertThat(line(rule, charge(DUE, "0.50", "0"), DUE.plusDays(1)).fee()).as("0.005 up").isEqualTo(hnl("0.01"));
        assertThat(line(rule, charge(DUE, "0.49", "0"), DUE.plusDays(1)).fee()).as("0.0049 down").isEqualTo(hnl("0.00"));
        assertThat(line(rule, charge(DUE, "1.50", "0"), DUE.plusDays(1)).fee()).as("0.015 up").isEqualTo(hnl("0.02"));
        assertThat(line(rule, charge(DUE, "2.50", "0"), DUE.plusDays(1)).fee()).as("0.025 up, not to even").isEqualTo(hnl("0.03"));
        assertThat(line(rule, charge(DUE, "0.01", "0"), DUE.plusDays(1)).fee()).as("0.0001 is no fee at cents")
                .isEqualTo(hnl("0.00"));
    }

    @Test
    void aPercentageWithFourDecimalsKeepsTheShareAtFourDecimalsBeforeRounding() {
        DunningRule rule = percentageRule(0, "3.3333", "1000");

        LateFeeLine line = line(rule, charge(DUE, "1234.56", "0"), DUE.plusDays(1));

        // 1234.56 x 3.3333 / 100 = 41.15 (41.1516...): four decimals first (Money's scale), then cents once.
        assertThat(line.rawFee().toPlainString()).isEqualTo("41.1516");
        assertThat(line.fee()).isEqualTo(hnl("41.15"));
    }

    @Test
    void theCapHoldsAPercentageFeeBackAndSaysSo() {
        DunningRule rule = percentageRule(0, "10", "75.50");

        LateFeeLine capped = line(rule, charge(DUE, "1000.00", "0"), DUE.plusDays(1));
        LateFeeLine under = line(rule, charge(DUE, "700.00", "0"), DUE.plusDays(1));
        LateFeeLine exactlyAtTheCap = line(rule, charge(DUE, "755.00", "0"), DUE.plusDays(1));

        assertThat(capped.rawFee()).isEqualTo(hnl("100.00"));
        assertThat(capped.capApplied()).isTrue();
        assertThat(capped.fee()).isEqualTo(hnl("75.50"));
        assertThat(capped.cap()).isEqualTo(hnl("75.50"));
        assertThat(under.capApplied()).isFalse();
        assertThat(under.fee()).isEqualTo(hnl("70.00"));
        assertThat(exactlyAtTheCap.capApplied()).as("equal to the cap is not held back").isFalse();
        assertThat(exactlyAtTheCap.fee()).isEqualTo(hnl("75.50"));
    }

    @Test
    void aFixedFeeAboveTheCapIsHeldBackToTheCapAndOneAboveTheBaseIsNotLimitedByIt() {
        DunningRule aboveCap = fixedRule(0, "300", "200");
        DunningRule aboveBase = fixedRule(0, "50", "200");

        LateFeeLine held = line(aboveCap, charge(DUE, "1000.00", "0"), DUE.plusDays(1));
        LateFeeLine tiny = line(aboveBase, charge(DUE, "10.00", "0"), DUE.plusDays(1));

        assertThat(held.rawFee()).isEqualTo(hnl("300.00"));
        assertThat(held.capApplied()).isTrue();
        assertThat(held.fee()).isEqualTo(hnl("200.00"));
        assertThat(tiny.fee()).as("the fee is not limited by the balance: the owner approved no such rule").isEqualTo(hnl("50.00"));
        assertThat(tiny.capApplied()).isFalse();
    }

    // --- The exemption (S4) ---

    @Test
    void aStudentThatHoldsAnExemptScholarshipPaysNoFeeAndTheLineSaysWhy() {
        DunningRule rule = fixedRule(0, "50", "200");
        ChargeBalance charge = charge(DUE, "1000.00", "0");

        LateFeeLine exempt = LateFeeCalculation.line(rule, charge, DUE.plusDays(20), Set.of(SCHOLARSHIP));
        LateFeeLine notExempt = LateFeeCalculation.line(rule, charge, DUE.plusDays(20), Set.of(OTHER_SCHOLARSHIP));

        assertThat(exempt.status()).isEqualTo(LateFeeStatus.EXEMPT);
        assertThat(exempt.exemptedBy()).containsExactly(SCHOLARSHIP);
        assertThat(exempt.fee()).isEqualTo(hnl("0"));
        assertThat(exempt.base()).as("the base is still shown").isEqualTo(hnl("1000.00"));
        assertThat(notExempt.status()).as("a scholarship the rule does not exempt does not count").isEqualTo(LateFeeStatus.FEE);
        assertThat(notExempt.exemptedBy()).isEmpty();
    }

    @Test
    void theExemptionAppliesToEveryOverdueChargeOfTheStudentAndTheTotalIsZero() {
        DunningRule rule = fixedRule(0, "50", "200");

        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, DUE.plusDays(20),
                List.of(charge(DUE, "100.00", "0"), charge(DUE.plusDays(1), "100.00", "0")), Set.of(SCHOLARSHIP));

        assertThat(simulation.lines()).extracting(LateFeeLine::status).containsOnly(LateFeeStatus.EXEMPT);
        assertThat(simulation.totalFee()).isEqualTo(hnl("0"));
    }

    // --- Another currency (A3) ---

    @Test
    void aChargeInAnotherCurrencyIsShownAsNotApplicableAndNeverConverted() {
        DunningRule rule = fixedRule(0, "50", "200");
        ChargeBalance dollars = new ChargeBalance(UUID.randomUUID(), "MENS", DUE, Money.of("100.00", CurrencyCode.USD),
                Money.zero(CurrencyCode.USD), Money.zero(CurrencyCode.USD));

        LateFeeLine line = line(rule, dollars, DUE.plusDays(10));

        assertThat(line.status()).isEqualTo(LateFeeStatus.OTHER_CURRENCY);
        assertThat(line.base()).isEqualTo(Money.of("100.00", CurrencyCode.USD));
        assertThat(line.fee()).as("in the currency of the rule, zero").isEqualTo(hnl("0"));
        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, DUE.plusDays(10),
                List.of(dollars, charge(DUE, "100.00", "0")), Set.of());
        assertThat(simulation.totalFee()).isEqualTo(hnl("50.00"));
        assertThat(simulation.currency()).isEqualTo(CurrencyCode.HNL);
    }

    // --- The precedence and the total ---

    @Test
    void theOrderOfTheChecksIsNotOverdueNoBalanceOtherCurrencyExemptGraceFee() {
        DunningRule rule = fixedRule(10, "50", "200");
        ChargeBalance inGrace = charge(DUE, "100.00", "0");

        assertThat(LateFeeCalculation.line(rule, inGrace, DUE.plusDays(3), Set.of(SCHOLARSHIP)).status())
                .as("exempt wins over the grace").isEqualTo(LateFeeStatus.EXEMPT);
        assertThat(line(rule, inGrace, DUE.plusDays(3)).status()).isEqualTo(LateFeeStatus.IN_GRACE);
        assertThat(line(rule, charge(DUE, "100.00", "100.00"), DUE.minusDays(1)).status())
                .as("not overdue wins over no balance").isEqualTo(LateFeeStatus.NOT_OVERDUE);
    }

    @Test
    void theTotalIsTheExactSumOfTheFeesInCents() {
        DunningRule rule = percentageRule(0, "5", "1000");

        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, DUE.plusDays(1),
                List.of(charge(DUE, "100.50", "0"), charge(DUE, "100.50", "0"), charge(DUE, "0.50", "0")), Set.of());

        assertThat(simulation.lines()).extracting(LateFeeLine::fee).containsExactlyInAnyOrder(hnl("5.03"), hnl("5.03"), hnl("0.03"));
        assertThat(simulation.totalFee()).isEqualTo(hnl("10.09"));
        assertThat(simulation.cutoff()).isEqualTo(DUE.plusDays(1));
    }

    @Test
    void anEmptyAccountSimulatesToNoLinesAndATotalOfZero() {
        LateFeeSimulation simulation = LateFeeCalculation.simulate(fixedRule(0, "50", "200"), DUE, List.of(), Set.of());

        assertThat(simulation.lines()).isEmpty();
        assertThat(simulation.totalFee()).isEqualTo(hnl("0"));
    }

    @Test
    void theSameInputsAlwaysGiveTheSameAnswer() {
        DunningRule rule = percentageRule(2, "7.25", "500");
        List<ChargeBalance> charges = List.of(charge(DUE, "999.99", "10.00"), charge(DUE.plusDays(10), "321.10", "0"));

        assertThat(LateFeeCalculation.simulate(rule, DUE.plusDays(45), charges, Set.of()))
                .isEqualTo(LateFeeCalculation.simulate(rule, DUE.plusDays(45), charges, Set.of()));
    }
}
