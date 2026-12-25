package com.confia.invoicing.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * An issued invoice, as the API answers it. {@code receiverHasRtn} says whether the document carries the RTN of the receiver: the RTN
 * itself is stored encrypted and is never returned, as the registry of guardians never returns it. The number is provisional in its
 * format (PENDING VALIDATION WITH THE ACCOUNTANT). {@code contentHash} is the SHA-256 of the canonical content, kept at issuance.
 */
public record InvoiceResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"invoice"}) String documentType,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"issued", "voided", "credited"}) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The CAI range that numbered it") UUID caiRangeId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Full number, EEE-PPP-TT-CCCCCCCC (provisional format)")
        String number,
        @Schema(requiredMode = RequiredMode.REQUIRED) String establishmentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) String emissionPointCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Type code of the document (provisional)") String typeCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The correlative within the range") long sequenceNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The CAI as it was when the document was issued") String cai,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "First number the SAR authorized") long authorizedFrom,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Last number the SAR authorized") long authorizedTo,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate issuanceDeadline,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant issuedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) IssuerResponse issuer,
        @Schema(requiredMode = RequiredMode.REQUIRED) String receiverName,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "Whether the receiver has an RTN on the document; the RTN itself is never returned")
        boolean receiverHasRtn,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney subtotal,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney discountTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED) InvoiceMoney taxTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "subtotal - discountTotal + taxTotal, what the payment applied")
        InvoiceMoney grandTotal,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The confirmed payment it was issued for") UUID paymentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "SHA-256 of the canonical content, 64 hex characters")
        String contentHash,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that issued it") UUID issuedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<InvoiceLineResponse> lines,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED,
                description = "The credit notes issued for this invoice, the oldest first; empty while it has none. Always sent by the "
                        + "server; optional in the contract so that clients written before the credit notes keep compiling")
        List<CreditNoteSummaryResponse> creditNotes,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED,
                description = "The latest request to void this invoice, decided or not; absent while nobody asked to void it")
        @JsonInclude(JsonInclude.Include.NON_NULL) InvoiceVoidRequestResponse voidRequest) {

    /** The issuer as the document copied it: the name, the RTN and the address of the institution. */
    public record IssuerResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) String rtn,
            @Schema(requiredMode = RequiredMode.REQUIRED) String address) {
    }
}
