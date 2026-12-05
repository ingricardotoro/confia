package com.confia.charges.web;

import com.confia.charges.application.AdjustmentView;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/**
 * A request for an adjustment, as the API answers it. {@code amount} is rounded by the server to the minor unit of its currency.
 * {@code status} is derived from the decision and from the clock, never stored: a request nobody decided is {@code EXPIRED} after
 * {@code expiresAt}. {@code decision} is absent while nobody decided. The reasons may name a person: they never reach a log through
 * {@code toString}.
 */
public record AdjustmentRequestResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID chargeId,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String studentCode,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String conceptCode,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String conceptName,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "The period of the charge as YYYY-MM")
        String periodLabel,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "How much is taken off what is owed on the charge")
        AccrualMoney amount,
        @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that made the request") UUID requestedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant requestedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "72 hours after the request: a request nobody decided by then is expired") Instant expiresAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED"})
        String status,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present only once the request was approved or rejected")
        @JsonInclude(JsonInclude.Include.NON_NULL) Decision decision) {

    static AdjustmentRequestResponse of(AdjustmentView view) {
        Decision decision = view.decision() == null ? null
                : new Decision(view.decision().kind(), view.decision().decidedBy(), view.decision().decidedAt(),
                        view.decision().reason(), view.decision().ledgerTransactionId());
        return new AdjustmentRequestResponse(view.id(), view.chargeId(), view.studentId(), view.studentCode(),
                view.conceptCode(), view.conceptName(), view.periodLabel(), AccrualMoney.of(view.amount()), view.reason(),
                view.requestedBy(), view.requestedAt(), view.expiresAt(), view.status(), decision);
    }

    @Override
    public String toString() {
        return "AdjustmentRequestResponse[id=" + id + ", status=" + status + "]";
    }

    /** What the decision left on the request: who, when, what and, for a rejection, why; for an approval, the ledger transaction. */
    @Schema(name = "AdjustmentDecision")
    public record Decision(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"APPROVED", "REJECTED"}) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that decided; never the requester")
            UUID decidedBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant decidedAt,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Why it was rejected; absent on an approval")
            String reason,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                    description = "The ADJUSTMENT transaction of the ledger the approval posted; absent on a rejection")
            UUID ledgerTransactionId) {

        @Override
        public String toString() {
            return "Decision[kind=" + kind + "]";
        }
    }
}
