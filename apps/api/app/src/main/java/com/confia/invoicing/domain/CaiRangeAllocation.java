package com.confia.invoicing.domain;

import java.util.Objects;

/**
 * The result of taking the next correlative of a range: the number and the range as it stands afterwards, with its counter
 * on that number (and {@code EXHAUSTED} when it was the last). The caller persists both in one transaction. It can only be
 * built by {@link CaiRange#allocate} (the constructor is package-private), so no caller can invent a number the range did
 * not give.
 */
public final class CaiRangeAllocation {

    private final long number;
    private final CaiRange range;

    CaiRangeAllocation(long number, CaiRange range) {
        Objects.requireNonNull(range, "range");
        if (number < 1 || number != range.currentNumber()) {
            throw new IllegalArgumentException("the correlative taken is the current number of the range");
        }
        this.number = number;
        this.range = range;
    }

    /** The correlative taken, at least one. */
    public long number() {
        return number;
    }

    /** The range after taking it; its {@code currentNumber()} is {@link #number()}. */
    public CaiRange range() {
        return range;
    }
}
