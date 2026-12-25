package com.confia.invoicing.domain;

/**
 * A run of consecutive correlatives, both ends included. The continuity report lists the numbers without a document as intervals,
 * so a counter that jumped by millions is one row and never a list of millions of numbers.
 *
 * @param from the first number of the run, at least 1
 * @param to the last number of the run, not before {@code from} and at most {@link CaiRange#MAX_NUMBER}
 */
public record NumberInterval(long from, long to) {

    public NumberInterval {
        if (from < 1 || to < from || to > CaiRange.MAX_NUMBER) {
            throw new IllegalArgumentException("a number interval holds at least one valid correlative");
        }
    }

    /** How many numbers the run holds. */
    public long count() {
        return to - from + 1;
    }
}
