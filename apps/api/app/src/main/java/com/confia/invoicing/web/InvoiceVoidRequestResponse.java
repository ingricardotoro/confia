package com.confia.invoicing.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/**
 * A request to void an invoice, as the API answers it. {@code status} is derived from the decision and from the clock of the database:
 * {@code PENDING} up to 72 hours after the request, {@code EXPIRED} after that when nobody decided, otherwise {@code APPROVED} or {@code
 * REJECTED}. The text of the reason may name a person; the audit trail keeps only its code. Every value is PROVISIONAL (risk R02).
 */
public record InvoiceVoidRequestResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The invoice to void") UUID invoiceId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Full number of the invoice, EEE-PPP-TT-CCCCCCCC (provisional format)")
        String invoiceNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The payment the invoice was issued for") UUID paymentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that issued the invoice") UUID issuedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"receiver_data_error", "payment_registered_in_error", "issued_in_error", "other"})
        String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The words of the person who asked") String reasonText,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that asked") UUID requestedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant requestedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The last moment the request can be decided: 72 hours after it") Instant expiresAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED"}) String status,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present once the request was approved or rejected")
        @JsonInclude(JsonInclude.Include.NON_NULL) InvoiceVoidDecisionResponse decision) {

    /** The text of the reason may name a person, so it never reaches a log through this record. */
    @Override
    public String toString() {
        return "InvoiceVoidRequestResponse[id=" + id + ", invoiceId=" + invoiceId + ", status=" + status + "]";
    }
}
