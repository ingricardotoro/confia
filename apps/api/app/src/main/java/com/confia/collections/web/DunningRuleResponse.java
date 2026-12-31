package com.confia.collections.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A late-fee rule, as the API answers it. {@code registeredBy} is there so a screen can hide the activation from the registrant; the
 * server refuses it anyway. {@code validTo} is only present once the rule is closed.
 */
public record DunningRuleResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Calendar days after the due date without a fee; the fee starts the day after")
        int graceDays,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"fixed", "percentage"}) String feeType,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "The fee of one charge, for a fixed rule")
        CollectionsMoney fixedFee,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, pattern = "^\\d{1,3}\\.\\d{4}$",
                description = "Percentage points of what is pending on the charge, with four decimals, for a percentage rule")
        String percentage,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The most one charge pays in late fee") CollectionsMoney cap,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}) String currency,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<ExemptScholarshipResponse> exemptScholarships,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate validFrom,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, format = "date") LocalDate validTo,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"pending", "active", "closed", "discarded"}) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that registered it") UUID registeredBy,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) UUID activatedBy,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) Instant activatedAt,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) Instant closedAt,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) UUID discardedBy,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) Instant discardedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) long version,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant updatedAt) {

    /** A scholarship whose holders pay no late fee under the rule. */
    public record ExemptScholarshipResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "The code of the scholarship") String code) {
    }
}
