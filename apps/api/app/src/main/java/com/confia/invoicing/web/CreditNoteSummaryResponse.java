package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/** A credit note as the detail of its invoice lists it: its number, when it was issued, what it credited and why. */
public record CreditNoteSummaryResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Full number, EEE-PPP-TT-CCCCCCCC (provisional format)") String number,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant issuedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "What the note credited, tax included") InvoiceMoney grandTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"amount_error", "concept_error", "later_scholarship_or_discount", "payment_refund", "other"})
        String reason) {
}
