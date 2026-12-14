package com.confia.payments.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * The decision on a request to transfer credit: who decided, when, and what. It is born once and never changes: the request keeps no
 * status. An approval names the {@code CREDIT_TRANSFER} ledger transaction it posted; a rejection carries its reason. The request
 * key and its hash make the decision idempotent.
 *
 * @param reason why it was rejected; {@code null} on an approval
 * @param ledgerTransactionId the transaction an approval posted; {@code null} on a rejection
 */
public record CreditTransferDecision(UUID id, UUID requestId, TransferDecisionKind kind, TransferReason reason,
        UUID ledgerTransactionId, UUID decidedBy, Instant decidedAt, String requestKey, String requestHash) {

    public CreditTransferDecision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(decidedBy, "decidedBy");
        Objects.requireNonNull(decidedAt, "decidedAt");
        // The database keeps microseconds: the answer to the request and the answer to its replay must be the same instant.
        decidedAt = decidedAt.truncatedTo(ChronoUnit.MICROS);
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        boolean approval = kind == TransferDecisionKind.APPROVED;
        if (approval != (ledgerTransactionId != null) || approval == (reason != null)) {
            throw new InvalidPaymentsValueException();
        }
    }

    /** Whether this decision answers the request: the same hash means the same request, the same actor and the same text. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "CreditTransferDecision[id=" + id + ", requestId=" + requestId + ", kind=" + kind + "]";
    }
}
