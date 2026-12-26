package com.confia.invoicing.application;

import com.confia.invoicing.domain.NumberInterval;

/** A run of consecutive numbers with no document, as the web layer reads it. */
public record NumberIntervalView(long from, long to, long count) {

    public static NumberIntervalView of(NumberInterval interval) {
        return new NumberIntervalView(interval.from(), interval.to(), interval.count());
    }
}
