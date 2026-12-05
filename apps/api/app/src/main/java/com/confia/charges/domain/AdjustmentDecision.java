package com.confia.charges.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The decision on a request for an adjustment: who decided, when, and what. It is born once and never changes: the request keeps no
 * status. An approval names the {@code ADJUSTMENT} ledger transaction it posted and a rejection carries its reason. The request key
 * and its hash make the decision idempotent.
 *
 * @param reason why it was rejected; {@code null} on an approval
 * @param ledgerTransactionId the transaction an approval posted; {@code null} on a rejection
 */
public record AdjustmentDecision(UUID id, UUID requestId, ManualChargeDecisionKind kind, ManualChargeReason reason,
        UUID ledgerTransactionId, UUID decidedBy, Instant decidedAt, String requestKey, String requestHash) {

    public AdjustmentDecision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(decidedBy, "decidedBy");
        Objects.requireNonNull(decidedAt, "decidedAt");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        boolean approval = kind == ManualChargeDecisionKind.APPROVED;
        if (approval != (ledgerTransactionId != null) || approval == (reason != null)) {
            throw new InvalidChargesValueException();
        }
    }

    /** Whether this decision answers the request: the same hash means the same request, the same actor and the same text. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "AdjustmentDecision[id=" + id + ", requestId=" + requestId + ", kind=" + kind + "]";
    }
}
