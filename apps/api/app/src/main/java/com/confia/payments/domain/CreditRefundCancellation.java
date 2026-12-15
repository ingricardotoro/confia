package com.confia.payments.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * The cancellation of an approved refund that nobody delivered: who cancelled, when and why. It is born once and never changes; its
 * existence releases the reservation of the refund. The request key and its hash make it idempotent.
 */
public record CreditRefundCancellation(UUID id, UUID requestId, RefundReason reason, UUID cancelledBy, Instant cancelledAt,
        String requestKey, String requestHash) {

    public CreditRefundCancellation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(cancelledBy, "cancelledBy");
        Objects.requireNonNull(cancelledAt, "cancelledAt");
        cancelledAt = cancelledAt.truncatedTo(ChronoUnit.MICROS);
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
    }

    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "CreditRefundCancellation[id=" + id + ", requestId=" + requestId + "]";
    }
}
