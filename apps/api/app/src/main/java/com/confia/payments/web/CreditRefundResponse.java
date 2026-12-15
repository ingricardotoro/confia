package com.confia.payments.web;

import com.confia.payments.application.CreditRefundView;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A request to refund credit, as the API answers it. {@code amount} is rounded by the server to the minor unit. {@code status} is
 * derived from the records of the request and from the clock, never stored: a request nobody decided is {@code EXPIRED} after
 * {@code expiresAt}; an approved one stays {@code APPROVED} until it is delivered or cancelled. {@code decision}, {@code
 * cancellation} and {@code delivery} are absent until each exists; once approved, {@code lines} holds the part of each payment the
 * approval reserves. The reasons may name a person: they never reach a log through {@code toString}.
 */
@Schema(name = "CreditRefund")
public record CreditRefundResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The student whose credit balance is refunded") UUID studentId,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String studentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The guardian who receives the money") UUID guardianId,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"CASH", "BANK_TRANSFER"}) String method,
        @Schema(requiredMode = RequiredMode.REQUIRED) PaymentMoney amount,
        @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that made the request") UUID requestedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant requestedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "72 hours after the request: a request nobody decided by then is expired") Instant expiresAt,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED", "CANCELLED", "DELIVERED"}) String status,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present only once the request was approved or rejected")
        @JsonInclude(JsonInclude.Include.NON_NULL) Decision decision,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present only once an approved refund was cancelled")
        @JsonInclude(JsonInclude.Include.NON_NULL) Cancellation cancellation,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "Present only once the refund was delivered")
        @JsonInclude(JsonInclude.Include.NON_NULL) Delivery delivery,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "What an approval reserves, payment by payment, oldest first; empty until then") List<Line> lines) {

    static CreditRefundResponse of(CreditRefundView view) {
        Decision decision = view.decision() == null ? null
                : new Decision(view.decision().kind(), view.decision().decidedBy(), view.decision().decidedAt(),
                        view.decision().reason());
        Cancellation cancellation = view.cancellation() == null ? null
                : new Cancellation(view.cancellation().cancelledBy(), view.cancellation().cancelledAt(),
                        view.cancellation().reason());
        Delivery delivery = view.delivery() == null ? null
                : new Delivery(view.delivery().deliveredBy(), view.delivery().deliveredAt(),
                        view.delivery().ledgerTransactionId(), view.delivery().cashSessionId(), view.delivery().cashMovementId(),
                        view.delivery().bankName(), view.delivery().bankReference());
        return new CreditRefundResponse(view.id(), view.studentId(), view.studentCode(), view.guardianId(), view.method(),
                PaymentMoney.of(view.amount()), view.reason(), view.requestedBy(), view.requestedAt(), view.expiresAt(),
                view.status(), decision, cancellation, delivery,
                view.lines().stream().map(line -> new Line(line.paymentId(), PaymentMoney.of(line.amount()))).toList());
    }

    @Override
    public String toString() {
        return "CreditRefundResponse[id=" + id + ", status=" + status + "]";
    }

    /** What the decision left on the request: who, when, what and, for a rejection, why. */
    @Schema(name = "CreditRefundDecision")
    public record Decision(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"APPROVED", "REJECTED"}) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that decided; never the requester")
            UUID decidedBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant decidedAt,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Why it was rejected; absent on an approval")
            String reason) {

        @Override
        public String toString() {
            return "Decision[kind=" + kind + "]";
        }
    }

    /** What the cancellation of an approved refund left: who, when and why. */
    @Schema(name = "CreditRefundCancellation")
    public record Cancellation(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID cancelledBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant cancelledAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) String reason) {

        @Override
        public String toString() {
            return "Cancellation[cancelledBy=" + cancelledBy + "]";
        }
    }

    /**
     * What the delivery left: who handed the money over, when, the REFUND transaction of the ledger and, for cash, the session and
     * the refund_out movement; for a transfer, the bank and the reference.
     */
    @Schema(name = "CreditRefundDelivery")
    public record Delivery(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID deliveredBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant deliveredAt,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The REFUND transaction of the ledger") UUID ledgerTransactionId,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Cash only: the open session of the cashier")
            UUID cashSessionId,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Cash only: the refund_out movement")
            UUID cashMovementId,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Transfer only") String bankName,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, description = "Transfer only") String bankReference) {

        @Override
        public String toString() {
            return "Delivery[deliveredBy=" + deliveredBy + "]";
        }
    }

    /** The part of one payment of the student that the approval reserves. */
    @Schema(name = "CreditRefundLine")
    public record Line(
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The payment the amount is taken from") UUID paymentId,
            @Schema(requiredMode = RequiredMode.REQUIRED) PaymentMoney amount) {
    }
}
