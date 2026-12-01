package com.confia.charges.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The decision on a request for a manual charge: who decided, when, and what. It is born once and never changes: the request keeps no
 * status, and "approved" or "rejected" is derived from the existence of this record. An approval names the {@code MANUAL} charge it
 * created and a rejection carries its reason. The request key and its hash make the decision idempotent: the same key with the same
 * request finds this record again.
 *
 * @param reason why it was rejected; {@code null} on an approval
 * @param chargeId the manual charge an approval created; {@code null} on a rejection
 * @param requestHash digest of what the request asked, to tell a replay from a different request under the same key
 */
public record ManualChargeDecision(UUID id, UUID requestId, ManualChargeDecisionKind kind, ManualChargeReason reason,
        UUID chargeId, UUID decidedBy, Instant decidedAt, String requestKey, String requestHash) {

    public ManualChargeDecision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(decidedBy, "decidedBy");
        Objects.requireNonNull(decidedAt, "decidedAt");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        boolean approval = kind == ManualChargeDecisionKind.APPROVED;
        if (approval != (chargeId != null) || approval == (reason != null)) {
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
        return "ManualChargeDecision[id=" + id + ", requestId=" + requestId + ", kind=" + kind + "]";
    }
}
