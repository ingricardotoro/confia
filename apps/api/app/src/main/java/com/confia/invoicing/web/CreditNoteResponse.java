package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * An issued credit note, as the API answers it. Like the invoice it never returns the RTN of the receiver, only whether the document
 * carries one. The number, the type code, the reasons and the way the tax is shared among notes are PROVISIONAL (PENDING VALIDATION WITH
 * THE ACCOUNTANT, risk R02). {@code contentHash} is the SHA-256 of the canonical content, kept at issuance.
 */
public record CreditNoteResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"credit_note"}) String documentType,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"issued"}) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The CAI range that numbered it") UUID caiRangeId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Full number, EEE-PPP-TT-CCCCCCCC (provisional format)") String number,
        @Schema(requiredMode = RequiredMode.REQUIRED) String establishmentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) String emissionPointCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Type code of the document (provisional)") String typeCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The correlative within the range") long sequenceNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The CAI as it was when the document was issued") String cai,
        @Schema(requiredMode = RequiredMode.REQUIRED) long authorizedFrom,
        @Schema(requiredMode = RequiredMode.REQUIRED) long authorizedTo,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate issuanceDeadline,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant issuedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceResponse.IssuerResponse issuer,
        @Schema(requiredMode = RequiredMode.REQUIRED) String receiverName,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "Whether the receiver has an RTN on the document; the RTN itself is never returned")
        boolean receiverHasRtn,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney subtotal,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney discountTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney taxTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "subtotal - discountTotal + taxTotal, what the note credits and leaves as credit")
        InvoiceMoney grandTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The payment the corrected invoice was issued for") UUID paymentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The invoice it corrects") UUID originalInvoiceId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The number of the invoice it corrects") String originalInvoiceNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"amount_error", "concept_error", "later_scholarship_or_discount", "payment_refund", "other"})
        String reason,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "The words of the person, when given") String reasonText,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "SHA-256 of the canonical content, 64 hex characters") String contentHash,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that issued it") UUID issuedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<CreditNoteLineResponse> lines) {
}
