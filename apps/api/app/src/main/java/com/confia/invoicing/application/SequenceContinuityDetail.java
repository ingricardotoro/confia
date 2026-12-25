package com.confia.invoicing.application;

import java.util.List;

/**
 * The continuity of one range with what proves it: the intervals of numbers that no document justifies (at most {@link
 * ViewSequenceContinuity#MAX_GAP_INTERVALS}; {@code gapIntervalsTruncated} says there are more, while the figures of the range stay
 * exact) and one page of its voided numbers.
 */
public record SequenceContinuityDetail(RangeContinuityView range, List<NumberIntervalView> gapIntervals,
        boolean gapIntervalsTruncated, Page<VoidedNumber> voidedNumbers) {

    public SequenceContinuityDetail {
        gapIntervals = List.copyOf(gapIntervals);
    }
}
