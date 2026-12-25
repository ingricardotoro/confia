package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

/** One page of the voided numbers of a range. */
public record VoidedNumberPageResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) List<VoidedNumberResponse> items,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Voided numbers of the range, in all pages") long total,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The page served, from 0") int page,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The page size served") int size) {
}
