package com.confia.collections.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The simulation of the late fee of a student at a cutoff day: the terms of the rule that were applied, one line per overdue charge
 * with every step of the calculation, and the total. Nothing here was applied to the ledger and no tax is computed on it.
 */
public record LateFeeSimulationResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The rule that was applied") UUID ruleId,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"pending", "active"}) String ruleStatus,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date", description = "The day of Honduras the fee was computed for") LocalDate cutoff,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}, description = "The currency of the rule and of the fees") String currency,
        @Schema(requiredMode = RequiredMode.REQUIRED) int graceDays,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"fixed", "percentage"}) String feeType,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) CollectionsMoney fixedFee,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, pattern = "^\\d{1,3}\\.\\d{4}$") String percentage,
        @Schema(requiredMode = RequiredMode.REQUIRED) CollectionsMoney cap,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Oldest due date first") List<Line> lines,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The sum of the fees of the lines, in the currency of the rule") CollectionsMoney totalFee) {

    /**
     * One overdue charge with a balance. The fee is zero unless the status is {@code fee}; {@code rawFee}, {@code cap} and {@code
     * capApplied} only mean something for that status.
     */
    public record Line(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID chargeId,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String conceptCode,
            @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate dueOn,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "What is pending on the charge at the simulation, in the currency of the charge") CollectionsMoney base,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Calendar days from the due date to the cutoff") long daysLate,
            @Schema(requiredMode = RequiredMode.REQUIRED, format = "date", description = "The last day without a fee; the fee starts the day after") LocalDate graceEndsOn,
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"other_currency", "exempt", "in_grace", "fee"}) String status,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "The fee at four decimals before the cap") CollectionsExactMoney rawFee,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "The cap of the rule") CollectionsMoney cap,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Whether the cap held the fee back") boolean capApplied,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The fee, rounded once to cents, half up") CollectionsMoney fee,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The scholarships that exempt the charge, only for the status exempt") List<ExemptScholarshipResponse> exemptedBy) {
    }

    /** A scholarship of the student that exempts the charge. */
    public record ExemptScholarshipResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String code) {
    }
}
