package com.confia.collections.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Independent verifier probes for the late fee (odd/tasks/collections-dunning-rules.md, S1 to S6, A2, A3). Amounts and people are
 * fictional.
 */
class LateFeeVerifierProbeTest {

    private static final Instant T0 = Instant.parse("2027-01-04T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 4);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final UUID EXEMPT = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID NOT_EXEMPT = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static DunningRule percentage(int grace, String percentage, String cap) {
        return DunningRule.register(UUID.randomUUID(), grace, "percentage", null, percentage, cap, "HNL", List.of(EXEMPT), TODAY,
                REGISTRANT, TODAY, T0);
    }

    private static DunningRule fixed(int grace, String fee, String cap) {
        return DunningRule.register(UUID.randomUUID(), grace, "fixed", fee, null, cap, "HNL", List.of(EXEMPT), TODAY, REGISTRANT,
                TODAY, T0);
    }

    private static ChargeBalance charge(LocalDate due, String total, String paid, String adjusted) {
        return new ChargeBalance(UUID.randomUUID(), "MENS", due, hnl(total), hnl(paid), hnl(adjusted));
    }

    private static LateFeeLine line(DunningRule rule, ChargeBalance charge, LocalDate cutoff) {
        return LateFeeCalculation.line(rule, charge, cutoff, Set.of());
    }

    @Test
    void aPercentageShareOfExactlyHalfACentRoundsUpOnce() {
        LateFeeLine line = line(percentage(0, "0.5", "100.00"), charge(TODAY, "1.00", "0", "0"), TODAY.plusDays(1));

        assertThat(line.rawFee().toPlainString()).isEqualTo("0.0050");
        assertThat(line.fee()).isEqualTo(hnl("0.01"));
    }

    @Test
    void aShareJustBelowHalfACentAtFourDecimalsIsRoundedFromItsFourDecimalValue() {
        // Exact share 1.00 x 0.4995 % = 0.004995: four decimals give 0.0050, then cents give 0.01. Rounding the exact share once
        // would give 0.00 (Money.percentageToMinorUnit). Observed value documented in the slice note as an owner decision.
        LateFeeLine line = line(percentage(0, "0.4995", "100.00"), charge(TODAY, "1.00", "0", "0"), TODAY.plusDays(1));

        assertThat(line.rawFee().toPlainString()).isEqualTo("0.0050");
        assertThat(line.fee()).isEqualTo(hnl("0.01"));
        assertThat(hnl("1.00").percentageToMinorUnit(com.confia.kernel.Percentage.of("0.4995"), java.math.RoundingMode.HALF_UP))
                .isEqualTo(hnl("0.00"));
    }

    @Test
    void theFeeStartsTheDayAfterTheLastGraceDayAcrossAFebruaryEnd() {
        DunningRule rule = fixed(28, "50.00", "100.00");
        ChargeBalance charge = charge(LocalDate.of(2027, 1, 31), "500.00", "0", "0");

        LateFeeLine lastGraceDay = line(rule, charge, LocalDate.of(2027, 2, 28));
        LateFeeLine dayAfter = line(rule, charge, LocalDate.of(2027, 3, 1));

        assertThat(lastGraceDay.graceEndsOn()).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(lastGraceDay.status()).isEqualTo(LateFeeStatus.IN_GRACE);
        assertThat(lastGraceDay.fee()).isEqualTo(hnl("0"));
        assertThat(dayAfter.status()).isEqualTo(LateFeeStatus.FEE);
        assertThat(dayAfter.daysLate()).isEqualTo(29);
        assertThat(dayAfter.fee()).isEqualTo(hnl("50.00"));
    }

    @Test
    void aCapSmallerThanThePercentageFeeHoldsItBackAndOneEqualDoesNotSayItHeld() {
        LateFeeLine held = line(percentage(0, "10", "50.00"), charge(TODAY, "1000.00", "0", "0"), TODAY.plusDays(1));
        LateFeeLine equal = line(percentage(0, "10", "100.00"), charge(TODAY, "1000.00", "0", "0"), TODAY.plusDays(1));

        assertThat(held.rawFee().toPlainString()).isEqualTo("100.0000");
        assertThat(held.capApplied()).isTrue();
        assertThat(held.fee()).isEqualTo(hnl("50.00"));
        assertThat(equal.capApplied()).isFalse();
        assertThat(equal.fee()).isEqualTo(hnl("100.00"));
    }

    @Test
    void aFixedFeeLargerThanThePendingBalanceIsNotLimitedByIt() {
        LateFeeLine line = line(fixed(0, "50.00", "100.00"), charge(TODAY, "100.00", "90.00", "0"), TODAY.plusDays(1));

        assertThat(line.base()).isEqualTo(hnl("10.00"));
        assertThat(line.fee()).as("observed: the fixed fee is charged whole over a 10.00 balance").isEqualTo(hnl("50.00"));
    }

    @Test
    void zeroAndOverpaidBalancesAreNotListedAndTheTotalIsZero() {
        DunningRule rule = fixed(0, "50.00", "100.00");
        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, TODAY.plusDays(10),
                List.of(charge(TODAY, "100.00", "100.00", "0"), charge(TODAY, "100.00", "80.00", "30.00")), Set.of());

        assertThat(simulation.lines()).isEmpty();
        assertThat(simulation.totalFee()).isEqualTo(hnl("0"));
    }

    @Test
    void aChargeInAnotherCurrencyIsNotApplicableNotConvertedAndAddsNothing() {
        DunningRule rule = fixed(0, "50.00", "100.00");
        ChargeBalance usd = new ChargeBalance(UUID.randomUUID(), "MENS", TODAY, Money.of("100.00", CurrencyCode.USD),
                Money.of("0", CurrencyCode.USD), Money.of("0", CurrencyCode.USD));
        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, TODAY.plusDays(10),
                List.of(usd, charge(TODAY, "100.00", "0", "0")), Set.of());

        assertThat(simulation.lines()).extracting(LateFeeLine::status)
                .containsExactlyInAnyOrder(LateFeeStatus.OTHER_CURRENCY, LateFeeStatus.FEE);
        LateFeeLine other = simulation.lines().stream().filter(l -> l.status() == LateFeeStatus.OTHER_CURRENCY).findFirst()
                .orElseThrow();
        assertThat(other.base()).isEqualTo(Money.of("100.00", CurrencyCode.USD));
        assertThat(other.fee()).isEqualTo(hnl("0"));
        assertThat(other.rawFee()).isNull();
        assertThat(simulation.totalFee()).isEqualTo(hnl("50.00"));
    }

    @Test
    void onlyAScholarshipTheRuleMarksExemptsAndItExemptsEveryCharge() {
        DunningRule rule = fixed(0, "50.00", "100.00");
        List<ChargeBalance> charges = List.of(charge(TODAY, "100.00", "0", "0"), charge(TODAY.plusDays(1), "100.00", "0", "0"));

        LateFeeSimulation notExempt = LateFeeCalculation.simulate(rule, TODAY.plusDays(10), charges, Set.of(NOT_EXEMPT));
        LateFeeSimulation exempt = LateFeeCalculation.simulate(rule, TODAY.plusDays(10), charges, Set.of(EXEMPT, NOT_EXEMPT));

        assertThat(notExempt.totalFee()).isEqualTo(hnl("100.00"));
        assertThat(exempt.lines()).allSatisfy(l -> {
            assertThat(l.status()).isEqualTo(LateFeeStatus.EXEMPT);
            assertThat(l.exemptedBy()).containsExactly(EXEMPT);
        });
        assertThat(exempt.totalFee()).isEqualTo(hnl("0"));
    }

    @Test
    void theCapIsPerChargeNotPerAccount() {
        DunningRule rule = percentage(0, "10", "30.00");
        LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, TODAY.plusDays(5),
                List.of(charge(TODAY, "1000.00", "0", "0"), charge(TODAY, "1000.00", "0", "0")), Set.of());

        assertThat(simulation.lines()).allSatisfy(l -> assertThat(l.fee()).isEqualTo(hnl("30.00")));
        assertThat(simulation.totalFee()).isEqualTo(hnl("60.00"));
    }

    @Test
    void theRegistrantNeverActivatesAndAnotherPersonDoes() {
        DunningRule rule = fixed(0, "50.00", "100.00");

        assertThatThrownBy(() -> rule.activate(REGISTRANT, TODAY, T0)).isInstanceOf(DunningRuleSelfActivationException.class);
        DunningRule active = rule.activate(APPROVER, TODAY, T0);
        assertThat(active.status()).isEqualTo(DunningRuleStatus.ACTIVE);
        assertThat(active.activatedBy()).isEqualTo(APPROVER);
    }

    @Test
    void activatingALaterRuleClosesTheOneInForceTheDayBeforeAndAnEqualStartIsRefused() {
        DunningRule inForce = fixed(0, "50.00", "100.00").activate(APPROVER, TODAY, T0);
        DunningRule later = DunningRule.register(UUID.randomUUID(), 0, "fixed", "60.00", null, "100.00", "HNL", List.of(),
                TODAY.plusDays(10), REGISTRANT, TODAY, T0).activate(APPROVER, TODAY, T0);
        DunningRule sameStart = fixed(0, "70.00", "100.00").activate(APPROVER, TODAY, T0);

        DunningRule closed = inForce.closedBefore(later, T0);
        assertThat(closed.status()).isEqualTo(DunningRuleStatus.CLOSED);
        assertThat(closed.validTo()).isEqualTo(TODAY.plusDays(9));
        assertThatThrownBy(() -> inForce.closedBefore(sameStart, T0)).isInstanceOf(DunningRuleStartNotAfterActiveException.class);
    }

    @Test
    void outOfRangeValuesAreRefusedAsValueErrors() {
        assertThatThrownBy(() -> percentage(0, "100.0001", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> percentage(0, "0", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> percentage(0, "-1", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> fixed(0, "0.005", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> fixed(0, "-5.00", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> fixed(0, "5.00", "0")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> fixed(-1, "5.00", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> fixed(366, "5.00", "10.00")).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThat(fixed(365, "5.00", "10.00").graceDays()).isEqualTo(365);
        assertThat(percentage(0, "100", "10.00").percentage().value().signum()).isPositive();
    }
}
