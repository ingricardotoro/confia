package com.confia.cashbox.application.api;

import com.confia.kernel.Money;
import com.confia.shared.security.AuthenticatedActor;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What {@code payments} asks of {@code cashbox} when the reversal of a cash payment is requested and approved
 * (docs/cortes/payments-reversal.md): whether the session where the money was collected is still open and, on approval, to take
 * the money back out of that very session with a {@code payment_out} movement, inside the database transaction the caller already
 * opened with the transactional component. It opens no transaction, applies no security context and retries nothing; the write
 * refuses to run without an active transaction. The session is locked {@code FOR UPDATE}, so the movement and a concurrent close
 * serialize, and the expected cash of the session already subtracts the movement without changing the formula of the close.
 *
 * <p>The movement is written by the actor of the transaction (the approver), who is not the cashier of the session: the money
 * never left the drawer, so the cash that the payment added is taken out again. The expected cash never goes below zero.
 */
public interface CashPaymentReversals {

    /**
     * Whether the session exists in the institution of {@code actor} and is open. A read: it takes no lock.
     *
     * @throws IllegalStateException when no transaction is active
     */
    boolean isSessionOpen(AuthenticatedActor actor, UUID sessionId);

    /**
     * Records the movement {@code payment_out} of {@code amount} in the session where the payment was collected.
     *
     * @param requestId the request, for the audit entry
     * @param paymentId the payment being reversed; it makes the movement idempotent
     * @param sessionId the session of the cash payment
     * @return the movement, or empty when the session is not open
     * @throws IllegalStateException when no transaction is active
     * @throws RuntimeException the cashbox error {@code cash-expected-negative} when the expected cash would end below zero
     */
    Optional<PaymentOut> recordPaymentOut(AuthenticatedActor actor, UUID requestId, UUID paymentId, UUID sessionId,
            Money amount);

    /** The movement a reversal of cash left. */
    record PaymentOut(UUID movementId) {

        public PaymentOut {
            Objects.requireNonNull(movementId, "movementId");
        }
    }
}
