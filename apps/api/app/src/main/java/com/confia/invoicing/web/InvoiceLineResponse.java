package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.UUID;

/**
 * One line of an invoice: the charge it invoices, its description, quantity, unit price (before discount and without tax), discount,
 * tax rate (absent when the line is exempt), tax and total. The identity of the line is {@code quantity x unitPrice - discountAmount
 * + taxAmount = lineTotal}. The proration of a charge paid in part is PENDING VALIDATION WITH THE ACCOUNTANT.
 */
public record InvoiceLineResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Position in the document, from 1") int lineNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID chargeId,
        @Schema(requiredMode = RequiredMode.REQUIRED) String description,
        @Schema(requiredMode = RequiredMode.REQUIRED) int quantity,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney unitPrice,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney discountAmount,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                description = "The tax rate in percentage points, as a string; absent for an exempt line") String taxRatePercent,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney taxAmount,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney lineTotal,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED,
                description = "What the credit notes issued so far leave of lineTotal to be credited; the whole line while none touched it. "
                        + "Always sent by the server; optional in the contract so that clients written before the credit notes keep compiling")
        InvoiceMoney uncreditedTotal) {
}
