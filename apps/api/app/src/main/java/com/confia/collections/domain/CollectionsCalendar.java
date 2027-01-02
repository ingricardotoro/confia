package com.confia.collections.domain;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The day of the late fee. Days late and the start of a rule are calendar days of Honduras ({@code America/Tegucigalpa}, UTC-6, no
 * daylight saving), so "today" is read in that zone whatever the zone of the server or of the clock: at 03:00 UTC it is still the
 * evening of the previous day in Honduras.
 */
public final class CollectionsCalendar {

    public static final ZoneId HONDURAS = ZoneId.of("America/Tegucigalpa");

    private CollectionsCalendar() {
    }

    public static LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(HONDURAS));
    }
}
