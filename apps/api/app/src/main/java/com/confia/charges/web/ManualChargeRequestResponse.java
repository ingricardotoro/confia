package com.confia.charges.web;

import com.confia.charges.application.ManualChargeView;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A request for a manual charge, as the API answers it. {@code tax} and {@code total} are what the server computed; every amount is
 * rounded by the server to the minor unit of its currency. {@code status} is derived from the decision and from the clock, never
 * stored: a request nobody decided is {@code EXPIRED} after {@code expiresAt}. {@code decision} is absent while nobody decided. The
 * reasons may name a person: they never reach a log through {@code toString}.
 */
public record ManualChargeRequestResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String studentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID paymentConceptId,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String conceptCode,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String conceptName,
        @Schema(requiredMode = RequiredMode.REQUIRED) String conceptCategory,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The period as YYYY-MM") String periodLabel,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate periodStart,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate periodEnd,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date") LocalDate dueOn,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The base amount the requester asked") AccrualMoney base,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The tax the server computed with the rate in force for the month")
        AccrualMoney tax,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The base plus the tax: what the account of the student will owe")
        AccrualMoney total,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                description = "The percentage the tax was computed with; absent when the concept is not taxable")
        String taxRatePercent,
        @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that made the request") UUID requestedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant requestedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "72 hours after the request: a request nobody decided by then is expired") Instant expiresAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED"})
        String status,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present only once the request was approved or rejected")
        @JsonInclude(JsonInclude.Include.NON_NULL) Decision decision) {

    static ManualChargeRequestResponse of(ManualChargeView view) {
        Decision decision = view.decision() == null ? null
                : new Decision(view.decision().kind(), view.decision().decidedBy(), view.decision().decidedAt(),
                        view.decision().reason(), view.decision().chargeId());
        return new ManualChargeRequestResponse(view.id(), view.studentId(), view.studentCode(), view.paymentConceptId(),
                view.conceptCode(), view.conceptName(), view.conceptCategory(), view.periodLabel(), view.periodStart(),
                view.periodEnd(), view.dueOn(), AccrualMoney.of(view.base()), AccrualMoney.of(view.tax()),
                AccrualMoney.of(view.total()), view.taxRatePercent(), view.reason(), view.requestedBy(), view.requestedAt(),
                view.expiresAt(), view.status(), decision);
    }

    @Override
    public String toString() {
        return "ManualChargeRequestResponse[id=" + id + ", status=" + status + "]";
    }

    /** What the decision left on the request: who, when, what and, for a rejection, why; for an approval, the charge it created. */
    public record Decision(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"APPROVED", "REJECTED"}) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that decided; never the requester")
            UUID decidedBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant decidedAt,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Why it was rejected; absent on an approval")
            String reason,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                    description = "The MANUAL charge the approval created; absent on a rejection") UUID chargeId) {

        @Override
        public String toString() {
            return "Decision[kind=" + kind + "]";
        }
    }
}
