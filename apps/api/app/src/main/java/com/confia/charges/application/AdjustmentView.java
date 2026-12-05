package com.confia.charges.application;

import com.confia.kernel.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * A request for an adjustment as the web layer may see it: the student code and the concept and period of the charge, which the
 * request does not hold, the status DERIVED from the decision and the clock (never stored), and the decision when there is one. The
 * request key and its hash stay inside. The amount is exact; the web layer rounds it for presentation. The reason may name a person:
 * it never reaches a log through {@code toString}.
 *
 * @param status {@code PENDING}, {@code APPROVED}, {@code REJECTED} or {@code EXPIRED}
 * @param decision {@code null} while nobody decided
 */
public record AdjustmentView(UUID id, UUID chargeId, UUID studentId, String studentCode, String conceptCode, String conceptName,
        String periodLabel, Money amount, String reason, UUID requestedBy, Instant requestedAt, Instant expiresAt, String status,
        Decision decision) {

    /**
     * What the decision left on the request: who, when, what, why (a rejection) and the ledger transaction (an approval).
     *
     * @param kind {@code APPROVED} or {@code REJECTED}
     */
    public record Decision(String kind, UUID decidedBy, Instant decidedAt, String reason, UUID ledgerTransactionId) {
    }

    @Override
    public String toString() {
        return "AdjustmentView[id=" + id + ", status=" + status + "]";
    }
}
