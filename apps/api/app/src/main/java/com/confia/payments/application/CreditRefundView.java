package com.confia.payments.application;

import com.confia.kernel.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A request to refund credit as the web layer may see it: the code of the student, which the request does not hold, the status
 * DERIVED from its records and the clock (never stored), the decision, the cancellation and the delivery when there are any and,
 * once approved, the part of each payment it reserves. The request key and its hash stay inside. The amount is exact; the web layer
 * rounds it for presentation. The reasons may name a person: they never reach a log through {@code toString}.
 *
 * @param method {@code CASH} or {@code BANK_TRANSFER}
 * @param status {@code PENDING}, {@code APPROVED}, {@code REJECTED}, {@code EXPIRED}, {@code CANCELLED} or {@code DELIVERED}
 * @param lines what an approval reserves, payment by payment, oldest first; empty until then
 */
public record CreditRefundView(UUID id, UUID studentId, String studentCode, UUID guardianId, String method, Money amount,
        String reason, UUID requestedBy, Instant requestedAt, Instant expiresAt, String status, Decision decision,
        Cancellation cancellation, Delivery delivery, List<Line> lines) {

    public CreditRefundView {
        lines = List.copyOf(lines);
    }

    /** What the decision left on the request: who, when, what and why (a rejection). */
    public record Decision(String kind, UUID decidedBy, Instant decidedAt, String reason) {
    }

    /** What the cancellation of an approved refund left: who, when and why. */
    public record Cancellation(UUID cancelledBy, Instant cancelledAt, String reason) {
    }

    /**
     * What the delivery left: who, when, the REFUND transaction of the ledger and, for cash, the session and the movement; for a
     * transfer, the bank and the reference.
     */
    public record Delivery(UUID deliveredBy, Instant deliveredAt, UUID ledgerTransactionId, UUID cashSessionId,
            UUID cashMovementId, String bankName, String bankReference) {
    }

    /** The part of one payment that the approval reserves. */
    public record Line(UUID paymentId, Money amount) {
    }

    @Override
    public String toString() {
        return "CreditRefundView[id=" + id + ", status=" + status + "]";
    }
}
