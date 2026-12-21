package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The consumption of a range, the days it has left and its alert levels, read with the day of Honduras
 * (docs/04-cumplimiento-fiscal-sar.md, section 5; the thresholds are provisional).
 */
class CaiRangeConsumptionTest {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    private static final LocalDate AUTHORIZED = LocalDate.of(2026, 1, 1);
    private static final LocalDate DEADLINE = LocalDate.of(2027, 6, 30);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final AlertThresholds THRESHOLDS = AlertThresholds.provisional();

    /** A range of 1,000 numbers from 1, with this many consumed. */
    private static CaiRange withConsumed(long consumed) {
        CaiRange registered = CaiRange.register(UUID.randomUUID(), "ABC", "invoice", "001", "001", 1, 1000, AUTHORIZED,
                DEADLINE, REGISTRANT, T0);
        return CaiRange.rehydrate(registered.id(), registered.cai(), registered.documentType(),
                registered.establishmentCode(), registered.emissionPointCode(), 1, 1000, consumed, AUTHORIZED, DEADLINE,
                CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0, null, null, null, 1, T0, T0);
    }

    private static Consumption consumption(long consumed, LocalDate today) {
        return withConsumed(consumed).consumption(today, THRESHOLDS);
    }

    private static final LocalDate FAR = DEADLINE.minusDays(200);

    // --- Counts and percentage ---

    @Test
    void nothingConsumedLeavesTheWholeRangeAndNoAlert() {
        Consumption none = consumption(0, FAR);

        assertThat(none.total()).isEqualTo(1000);
        assertThat(none.consumed()).isZero();
        assertThat(none.remaining()).isEqualTo(1000);
        assertThat(none.percentConsumed()).isEqualByComparingTo("0.00");
        assertThat(none.consumptionLevel()).isEqualTo(AlertLevel.NONE);
        assertThat(none.alertLevel()).isEqualTo(AlertLevel.NONE);
    }

    @Test
    void theConsumedCountIsTheCurrentNumberMinusTheNumberBeforeTheFirst() {
        CaiRange registered = CaiRange.register(UUID.randomUUID(), "ABC", "invoice", "001", "001", 500, 599, AUTHORIZED,
                DEADLINE, REGISTRANT, T0);

        Consumption fresh = registered.consumption(FAR, THRESHOLDS);

        assertThat(fresh.total()).isEqualTo(100);
        assertThat(fresh.consumed()).isZero();
        assertThat(fresh.remaining()).isEqualTo(100);
    }

    @Test
    void aSingleNumberRangeIsFullyConsumedByItsOnlyNumber() {
        CaiRange single = CaiRange.rehydrate(UUID.randomUUID(), "ABC", FiscalDocumentType.INVOICE, "001", "001", 7, 7, 7,
                AUTHORIZED, DEADLINE, CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0, null, null, null, 1, T0, T0);

        Consumption full = single.consumption(FAR, THRESHOLDS);

        assertThat(full.total()).isEqualTo(1);
        assertThat(full.consumed()).isEqualTo(1);
        assertThat(full.remaining()).isZero();
        assertThat(full.percentConsumed()).isEqualByComparingTo("100.00");
        assertThat(full.consumptionLevel()).isEqualTo(AlertLevel.CRITICAL);
    }

    @Test
    void thePercentageIsRoundedHalfUpToTwoDecimals() {
        CaiRange third = CaiRange.rehydrate(UUID.randomUUID(), "ABC", FiscalDocumentType.INVOICE, "001", "001", 1, 3, 1,
                AUTHORIZED, DEADLINE, CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0, null, null, null, 1, T0, T0);
        CaiRange twoThirds = CaiRange.rehydrate(UUID.randomUUID(), "ABC", FiscalDocumentType.INVOICE, "001", "001", 1, 3,
                2, AUTHORIZED, DEADLINE, CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0, null, null, null, 1, T0, T0);

        assertThat(third.consumption(FAR, THRESHOLDS).percentConsumed()).isEqualTo(new BigDecimal("33.33"));
        assertThat(twoThirds.consumption(FAR, THRESHOLDS).percentConsumed()).isEqualTo(new BigDecimal("66.67"));
    }

    // --- Levels by consumption: 70 / 85 / 95 ---

    @Test
    void theLevelByConsumptionChangesExactlyAtEachThreshold() {
        assertThat(consumption(699, FAR).consumptionLevel()).isEqualTo(AlertLevel.NONE);
        assertThat(consumption(700, FAR).consumptionLevel()).isEqualTo(AlertLevel.INFORMATIVE);
        assertThat(consumption(849, FAR).consumptionLevel()).isEqualTo(AlertLevel.INFORMATIVE);
        assertThat(consumption(850, FAR).consumptionLevel()).isEqualTo(AlertLevel.WARNING);
        assertThat(consumption(949, FAR).consumptionLevel()).isEqualTo(AlertLevel.WARNING);
        assertThat(consumption(950, FAR).consumptionLevel()).isEqualTo(AlertLevel.CRITICAL);
        assertThat(consumption(1000, FAR).consumptionLevel()).isEqualTo(AlertLevel.CRITICAL);
    }

    @Test
    void aRoundedPercentageNeverRaisesTheLevelBeforeTheThresholdIsReached() {
        // 69,996 of 100,000 is 69.996 %: it rounds to 70.00 for display and is still below the 70 % threshold.
        CaiRange almost = CaiRange.rehydrate(UUID.randomUUID(), "ABC", FiscalDocumentType.INVOICE, "001", "001", 1,
                100_000, 69_996, AUTHORIZED, DEADLINE, CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0, null, null, null,
                1, T0, T0);

        Consumption view = almost.consumption(FAR, THRESHOLDS);

        assertThat(view.percentConsumed()).isEqualByComparingTo("70.00");
        assertThat(view.consumptionLevel()).isEqualTo(AlertLevel.NONE);
    }

    // --- Days remaining and levels by days: 60 / 30 / 15 ---

    @Test
    void theDaysRemainingAreCountedFromTodayToTheDeadline() {
        assertThat(consumption(0, DEADLINE.minusDays(61)).daysRemaining()).isEqualTo(61);
        assertThat(consumption(0, DEADLINE).daysRemaining()).as("the deadline day itself").isZero();
        assertThat(consumption(0, DEADLINE.plusDays(1)).daysRemaining()).as("clamped, never negative").isZero();
        assertThat(consumption(0, DEADLINE.plusDays(40)).daysRemaining()).isZero();
    }

    @Test
    void theLevelByDaysChangesExactlyAtEachThreshold() {
        assertThat(consumption(0, DEADLINE.minusDays(61)).deadlineLevel()).isEqualTo(AlertLevel.NONE);
        assertThat(consumption(0, DEADLINE.minusDays(60)).deadlineLevel()).isEqualTo(AlertLevel.INFORMATIVE);
        assertThat(consumption(0, DEADLINE.minusDays(31)).deadlineLevel()).isEqualTo(AlertLevel.INFORMATIVE);
        assertThat(consumption(0, DEADLINE.minusDays(30)).deadlineLevel()).isEqualTo(AlertLevel.WARNING);
        assertThat(consumption(0, DEADLINE.minusDays(16)).deadlineLevel()).isEqualTo(AlertLevel.WARNING);
        assertThat(consumption(0, DEADLINE.minusDays(15)).deadlineLevel()).isEqualTo(AlertLevel.CRITICAL);
        assertThat(consumption(0, DEADLINE).deadlineLevel()).as("last valid day").isEqualTo(AlertLevel.CRITICAL);
    }

    @Test
    void theOverallLevelIsTheHigherOfTheTwo() {
        assertThat(consumption(700, DEADLINE.minusDays(15)).alertLevel()).isEqualTo(AlertLevel.CRITICAL);
        assertThat(consumption(950, DEADLINE.minusDays(60)).alertLevel()).isEqualTo(AlertLevel.CRITICAL);
        assertThat(consumption(850, DEADLINE.minusDays(60)).alertLevel()).isEqualTo(AlertLevel.WARNING);
        assertThat(consumption(700, DEADLINE.minusDays(61)).alertLevel()).isEqualTo(AlertLevel.INFORMATIVE);
        assertThat(consumption(699, DEADLINE.minusDays(61)).alertLevel()).isEqualTo(AlertLevel.NONE);
    }

    // --- The displayed status ---

    @Test
    void theLastDayBeforeTheDeadlineIsStillActiveAndTheDayAfterShowsExpired() {
        CaiRange active = withConsumed(10);

        assertThat(active.displayStatus(DEADLINE)).isEqualTo(CaiRangeStatus.ACTIVE);
        assertThat(active.displayStatus(DEADLINE.plusDays(1))).isEqualTo(CaiRangeStatus.EXPIRED);
        assertThat(active.consumption(DEADLINE.plusDays(1), THRESHOLDS).alertLevel())
                .as("an expired range raises no alert, it is already blocked").isEqualTo(AlertLevel.NONE);
    }

    @Test
    void aPendingRangePastItsDeadlineAlsoShowsExpiredButASuspendedOneStaysSuspended() {
        CaiRange pending = CaiRange.register(UUID.randomUUID(), "ABC", "invoice", "001", "001", 1, 10, AUTHORIZED, DEADLINE,
                REGISTRANT, T0);
        CaiRange suspended = pending.suspend(APPROVER, "Motivo", T0);
        CaiRange exhausted = CaiRange.rehydrate(UUID.randomUUID(), "ABC", FiscalDocumentType.INVOICE, "001", "001", 1, 10,
                10, AUTHORIZED, DEADLINE, CaiRangeStatus.EXHAUSTED, REGISTRANT, APPROVER, T0, null, null, null, 2, T0, T0);
        LocalDate after = DEADLINE.plusDays(1);

        assertThat(pending.displayStatus(after)).isEqualTo(CaiRangeStatus.EXPIRED);
        assertThat(pending.displayStatus(DEADLINE)).isEqualTo(CaiRangeStatus.PENDING);
        assertThat(suspended.displayStatus(after)).isEqualTo(CaiRangeStatus.SUSPENDED);
        assertThat(exhausted.displayStatus(after)).isEqualTo(CaiRangeStatus.EXHAUSTED);
        assertThat(exhausted.consumption(FAR, THRESHOLDS).alertLevel()).isEqualTo(AlertLevel.NONE);
        assertThat(suspended.consumption(FAR, THRESHOLDS).alertLevel()).isEqualTo(AlertLevel.NONE);
    }

    // --- The thresholds are a value, not a constant of the aggregate ---

    @Test
    void anotherSetOfThresholdsMovesTheLevelsWithoutTouchingTheAggregate() {
        AlertThresholds strict = new AlertThresholds(10, 20, 30, 300, 200, 100);

        Consumption view = withConsumed(250).consumption(DEADLINE.minusDays(250), strict);

        assertThat(view.consumptionLevel()).isEqualTo(AlertLevel.WARNING);
        assertThat(view.deadlineLevel()).isEqualTo(AlertLevel.INFORMATIVE);
        assertThat(view.alertLevel()).isEqualTo(AlertLevel.WARNING);
    }
}
