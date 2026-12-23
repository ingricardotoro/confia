package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.UUID;

/**
 * One line of a credit note: the line of the invoice it credits and the same content every document line has ({@code quantity x
 * unitPrice - discountAmount + taxAmount = lineTotal}). The proration of the tax is PENDING VALIDATION WITH THE ACCOUNTANT.
 */
public record CreditNoteLineResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Position in the note, from 1") int lineNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Position of the invoice line this line credits") int originalLineNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID chargeId,
        @Schema(requiredMode = RequiredMode.REQUIRED) String description,
        @Schema(requiredMode = RequiredMode.REQUIRED) int quantity,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney unitPrice,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney discountAmount,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                description = "The tax rate in percentage points, as a string; absent for an exempt line") String taxRatePercent,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney taxAmount,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney lineTotal) {
}
