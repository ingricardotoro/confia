package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The continuity of the numbering of one CAI range, as the API answers it (docs/cortes/invoicing-sequence-continuity.md). Numbers are
 * whole numbers that fit a JSON number (a range is capped at 2^53 - 1). Every figure is derived on every read; nothing is stored. No
 * personal data. PROVISIONAL, pending the accountant (risk R02).
 */
public record RangeContinuityResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The CAI range") UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) String cai,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"invoice", "credit_note", "debit_note", "receipt"})
        String documentType,
        @Schema(requiredMode = RequiredMode.REQUIRED) String establishmentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) String emissionPointCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "First number the SAR authorized") long rangeFrom,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Last number the SAR authorized") long rangeTo,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Last number consumed; rangeFrom - 1 until the first one")
        long currentNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED) LocalDate authorizedOn,
        @Schema(requiredMode = RequiredMode.REQUIRED) LocalDate issuanceDeadline,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The status the range shows today in Honduras: a pending or "
                + "active range past its deadline shows expired",
                allowableValues = {"pending", "active", "exhausted", "expired", "suspended"}) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers authorized: rangeTo - rangeFrom + 1") long authorizedNumbers,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Documents of the range, whatever their status") long issued,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Documents in force: issued or credited") long inForce,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Documents voided") long voided,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Voided documents backed by an APPROVED void decision") long justifiedVoided,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Voided documents with no APPROVED decision: an unjustified gap")
        long voidedWithoutDecision,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers up to the counter that have no document: an unjustified gap")
        long missingNumbers,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "missingNumbers + voidedWithoutDecision; zero is the expected value")
        long unjustifiedGaps,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Documents numbered after the counter: an integrity defect, not a gap")
        long documentsBeyondCounter,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when unjustifiedGaps or documentsBeyondCounter is above zero")
        boolean hasIntegrityDefect,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers after the counter of a suspended, expired or exhausted "
                + "range: reported apart, not gaps (pending validation with the accountant)") long unusedNumbers,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers after the counter of a pending or active range, "
                + "which can still be issued") long availableNumbers) {
}
