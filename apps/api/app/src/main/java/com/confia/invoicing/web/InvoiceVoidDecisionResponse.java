package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/** What decided a void request: the outcome, who decided and when (the clock of the database). */
public record InvoiceVoidDecisionResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"APPROVED", "REJECTED"}) String outcome,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that decided; never the issuer of the invoice "
                + "nor the one who asked") UUID decidedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant decidedAt) {
}
