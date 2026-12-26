package com.confia.invoicing.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/**
 * A number whose invoice is voided. {@code justified} is true only when an APPROVED decision backs the void, and then {@code decision}
 * says who decided, when, and the code of the reason; the text of the reason, which may name a person, is never returned here.
 */
public record VoidedNumberResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The voided invoice") UUID documentId,
        @Schema(requiredMode = RequiredMode.REQUIRED) long sequenceNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Full number, EEE-PPP-TT-CCCCCCCC (provisional format)")
        String documentNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant issuedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when an APPROVED void decision backs the number") boolean justified,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present when justified")
        @JsonInclude(JsonInclude.Include.NON_NULL) ApprovedDecision decision) {

    /** The approved decision that justifies the number. */
    public record ApprovedDecision(
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant decidedAt,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that approved the void") UUID decidedBy,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Code of the reason of the request; never its text",
                    allowableValues = {"receiver_data_error", "payment_registered_in_error", "issued_in_error", "other"})
            String reasonCode) {
    }
}
