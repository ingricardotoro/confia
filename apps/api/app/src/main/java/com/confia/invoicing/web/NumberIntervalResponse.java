package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/** A run of consecutive numbers with no document, both ends included. */
public record NumberIntervalResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "First number of the run") long from,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Last number of the run") long to,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "How many numbers the run holds") long count) {
}
