package com.confia.payments.application;

import com.confia.kernel.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * A request for the reversal of a payment as the web layer may see it: the student code, which the
 * request does not hold, the status DERIVED from the decision and the clock (never stored), and the decision when there is one. The
 * request key and its hash stay inside. The amount is exact; the web layer rounds it for presentation. The reasons may name a person:
 * they never reach a log through {@code toString}.
 *
 * @param status {@code PENDING}, {@code APPROVED}, {@code REJECTED} or {@code EXPIRED}
 * @param decision {@code null} while nobody decided
 */
public record PaymentReversalView(UUID id, UUID paymentId, UUID studentId, String studentCode, Money amount,
        String reason, UUID requestedBy, Instant requestedAt, Instant expiresAt, String status, Decision decision) {

    /**
     * What the decision left on the request: who, when, what, why (a rejection), the REVERSAL transaction (an approval) and the
     * payment_out movement (an approval of cash).
     *
     * @param kind {@code APPROVED} or {@code REJECTED}
     */
    public record Decision(String kind, UUID decidedBy, Instant decidedAt, String reason, UUID ledgerTransactionId,
            UUID cashMovementId) {
    }

    @Override
    public String toString() {
        return "PaymentReversalView[id=" + id + ", status=" + status + "]";
    }
}
