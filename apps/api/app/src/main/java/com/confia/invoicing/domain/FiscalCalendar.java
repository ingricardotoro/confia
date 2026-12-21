package com.confia.invoicing.domain;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The fiscal day. A deadline of a range is a day of Honduras ({@code America/Tegucigalpa}, UTC-6, no daylight saving), so
 * "today" is read in that zone whatever the zone of the server or of the clock: at 03:00 UTC it is still the evening of the
 * previous day in Honduras.
 */
public final class FiscalCalendar {

    public static final ZoneId HONDURAS = ZoneId.of("America/Tegucigalpa");

    private FiscalCalendar() {
    }

    public static LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(HONDURAS));
    }
}
