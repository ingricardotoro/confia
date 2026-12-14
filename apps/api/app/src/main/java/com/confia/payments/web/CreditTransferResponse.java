package com.confia.payments.web;

import com.confia.payments.application.CreditTransferView;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A request to transfer credit to a sibling, as the API answers it. {@code amount} is rounded by the server to the minor unit. {@code
 * status} is derived from the decision and from the clock, never stored: a request nobody decided is {@code EXPIRED} after {@code
 * expiresAt}. {@code decision} is absent while nobody decided; once approved, {@code lines} holds the payment and charge pairs the
 * amount paid. The reasons may name a person: they never reach a log through {@code toString}.
 */
@Schema(name = "CreditTransfer")
public record CreditTransferResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The student whose credit balance gives the amount")
        UUID fromStudentId,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String fromStudentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The sibling whose open charges receive it") UUID toStudentId,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String toStudentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) PaymentMoney amount,
        @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that made the request") UUID requestedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant requestedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "72 hours after the request: a request nobody decided by then is expired") Instant expiresAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED"})
        String status,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present only once the request was approved or rejected")
        @JsonInclude(JsonInclude.Include.NON_NULL) Decision decision,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "The payment and charge pairs an approval paid, in the order they were applied; empty until then")
        List<CreditLineResponse> lines) {

    static CreditTransferResponse of(CreditTransferView view) {
        Decision decision = view.decision() == null ? null
                : new Decision(view.decision().kind(), view.decision().decidedBy(), view.decision().decidedAt(),
                        view.decision().reason(), view.decision().ledgerTransactionId());
        return new CreditTransferResponse(view.id(), view.fromStudentId(), view.fromStudentCode(), view.toStudentId(),
                view.toStudentCode(), PaymentMoney.of(view.amount()), view.reason(), view.requestedBy(), view.requestedAt(),
                view.expiresAt(), view.status(), decision, view.lines().stream().map(CreditLineResponse::of).toList());
    }

    @Override
    public String toString() {
        return "CreditTransferResponse[id=" + id + ", status=" + status + "]";
    }

    /** What the decision left on the request: who, when, what and, for a rejection, why; for an approval, what it posted. */
    @Schema(name = "CreditTransferDecision")
    public record Decision(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"APPROVED", "REJECTED"}) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that decided; never the requester")
            UUID decidedBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant decidedAt,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Why it was rejected; absent on an approval")
            String reason,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                    description = "The CREDIT_TRANSFER transaction of the ledger the approval posted; absent on a rejection")
            UUID ledgerTransactionId) {

        @Override
        public String toString() {
            return "Decision[kind=" + kind + "]";
        }
    }
}
