package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/** One row of the list of invoices: enough to find a document and open it. */
public record InvoiceSummaryResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Full number (provisional format)") String number,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"issued", "voided", "credited"}) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant issuedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) String receiverName,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney grandTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID paymentId) {
}
