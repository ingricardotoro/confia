package com.confia.payments.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * The delivery of an approved refund: the moment the money leaves, once per request. It names the {@code REFUND} transaction of the
 * ledger it posted and, for cash, the session of the cashier who handed the money over and the {@code refund_out} movement it left
 * there; for a transfer, the bank and the reference. The request key and its hash make it idempotent.
 *
 * @param cashSessionId the open session of the cashier; {@code null} for a transfer
 * @param cashMovementId the {@code refund_out} movement; {@code null} for a transfer
 * @param transfer the bank and the reference; {@code null} for cash
 */
public record CreditRefundDelivery(UUID id, UUID requestId, UUID ledgerTransactionId, UUID cashSessionId, UUID cashMovementId,
        TransferReference transfer, UUID deliveredBy, Instant deliveredAt, String requestKey, String requestHash) {

    public CreditRefundDelivery {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(ledgerTransactionId, "ledgerTransactionId");
        Objects.requireNonNull(deliveredBy, "deliveredBy");
        Objects.requireNonNull(deliveredAt, "deliveredAt");
        deliveredAt = deliveredAt.truncatedTo(ChronoUnit.MICROS);
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        boolean cash = cashSessionId != null;
        if (cash != (cashMovementId != null) || cash == (transfer != null)) {
            throw new InvalidPaymentsValueException();
        }
    }

    /** Whether this delivery answers the request: the same hash means the same request, the same actor and the same data. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The reference is a financial identifier: it never reaches a log whole. */
    @Override
    public String toString() {
        return "CreditRefundDelivery[id=" + id + ", requestId=" + requestId + "]";
    }
}
