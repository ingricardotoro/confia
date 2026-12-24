package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** The fiscal day is the day of Honduras (UTC-6, no daylight saving), never the day of the server. */
class FiscalCalendarTest {

    private static Clock at(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    @Test
    void threeInTheMorningUtcIsStillThePreviousDayInHonduras() {
        assertThat(FiscalCalendar.today(at("2026-12-19T03:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 18));
        assertThat(FiscalCalendar.today(at("2026-12-19T05:59:59Z"))).isEqualTo(LocalDate.of(2026, 12, 18));
    }

    @Test
    void sixInTheMorningUtcIsMidnightInHondurasAndStartsTheNextDay() {
        assertThat(FiscalCalendar.today(at("2026-12-19T06:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 19));
    }

    @Test
    void theDayOfAnInstantChangesAtSixInTheMorningUtc() {
        assertThat(FiscalCalendar.dayOf(Instant.parse("2026-12-19T05:59:59.999999Z"))).isEqualTo(LocalDate.of(2026, 12, 18));
        assertThat(FiscalCalendar.dayOf(Instant.parse("2026-12-19T06:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(FiscalCalendar.dayOf(Instant.parse("2026-07-01T05:59:59Z"))).as("no daylight saving in July")
                .isEqualTo(LocalDate.of(2026, 6, 30));
    }

    @Test
    void theDayDoesNotDependOnTheZoneOfTheClock() {
        Clock inTokyo = Clock.fixed(Instant.parse("2026-12-19T03:00:00Z"), java.time.ZoneId.of("Asia/Tokyo"));

        assertThat(FiscalCalendar.today(inTokyo)).isEqualTo(LocalDate.of(2026, 12, 18));
    }

    @Test
    void theDeadlineDayIsStillValidAtTheLastSecondOfHondurasAndExpiredAtItsMidnight() {
        LocalDate deadline = LocalDate.of(2026, 12, 18);
        CaiRange active = CaiRange.rehydrate(java.util.UUID.randomUUID(), "ABC", FiscalDocumentType.INVOICE, "001", "001",
                1, 10, 0, LocalDate.of(2026, 1, 1), deadline, CaiRangeStatus.ACTIVE, java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(), Instant.parse("2026-02-01T00:00:00Z"), null, null, null, 1,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"));

        // 2026-12-19T05:59:59Z is 23:59:59 of the 18th in Honduras; a UTC reading would say the 19th and expire it.
        assertThat(active.displayStatus(FiscalCalendar.today(at("2026-12-19T05:59:59Z"))))
                .isEqualTo(CaiRangeStatus.ACTIVE);
        assertThat(active.displayStatus(FiscalCalendar.today(at("2026-12-19T06:00:00Z"))))
                .isEqualTo(CaiRangeStatus.EXPIRED);
    }
}
