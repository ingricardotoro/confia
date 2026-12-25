package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

/**
 * The continuity of one range with what proves it: the intervals of numbers no document justifies and one page of its voided numbers.
 * The figures of {@code range} are exact whatever the size of the lists.
 */
public record SequenceContinuityDetailResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) RangeContinuityResponse range,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Runs of consumed numbers that have no document, ascending; "
                + "at most 200") List<NumberIntervalResponse> gapIntervals,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when there are more intervals than the ones listed")
        boolean gapIntervalsTruncated,
        @Schema(requiredMode = RequiredMode.REQUIRED) VoidedNumberPageResponse voidedNumbers) {
}
