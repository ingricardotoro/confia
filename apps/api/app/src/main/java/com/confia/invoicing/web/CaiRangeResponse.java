package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A CAI range, as the API answers it, with its consumption as of today in Honduras. The status is the one the range SHOWS:
 * an overdue pending or active range reads {@code expired}. {@code registeredBy} is there so a screen can hide the
 * activation from the registrant; the server refuses it anyway.
 */
public record CaiRangeResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) String cai,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"invoice", "credit_note", "debit_note", "receipt"}) String documentType,
        @Schema(requiredMode = RequiredMode.REQUIRED) String establishmentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) String emissionPointCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "First authorized number") long rangeFrom,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Last authorized number") long rangeTo,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "Last number assigned; rangeFrom - 1 until the first one") long currentNumber,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate authorizedOn,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate issuanceDeadline,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"pending", "active", "exhausted", "expired", "suspended"}) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that registered it") UUID registeredBy,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) UUID activatedBy,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) Instant activatedAt,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) UUID suspendedBy,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) Instant suspendedAt,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String suspensionReason,
        @Schema(requiredMode = RequiredMode.REQUIRED) long version,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant updatedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) CaiRangeConsumptionResponse consumption) {

    /** What the range has used and how urgent it is. The alert thresholds are provisional (docs/04, section 5). */
    public record CaiRangeConsumptionResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers authorized") long total,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers already assigned") long consumed,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Numbers left") long remaining,
            @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^\\d{1,3}\\.\\d{2}$",
                    description = "Percent consumed as a string with two decimals, rounded half up for display") String percentConsumed,
            @Schema(requiredMode = RequiredMode.REQUIRED,
                    description = "Days from today in Honduras to the deadline; 0 on the deadline day and after it") long daysRemaining,
            @Schema(requiredMode = RequiredMode.REQUIRED,
                    allowableValues = {"none", "informative", "warning", "critical"}) String consumptionLevel,
            @Schema(requiredMode = RequiredMode.REQUIRED,
                    allowableValues = {"none", "informative", "warning", "critical"}) String deadlineLevel,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The higher of the two levels",
                    allowableValues = {"none", "informative", "warning", "critical"}) String alertLevel) {
    }
}
