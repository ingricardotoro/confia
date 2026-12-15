package com.confia.cashbox.application.api;

import com.confia.kernel.Money;
import com.confia.shared.security.AuthenticatedActor;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What {@code payments} asks of {@code cashbox} when a cashier hands over the cash of a refund of credit
 * (docs/cortes/payments-credit-refund.md): to leave a {@code refund_out} movement in the OPEN session of that cashier, inside the
 * database transaction the caller already opened with the transactional component. It opens no transaction, applies no security
 * context and retries nothing; it refuses to run without an active transaction. The session is locked {@code FOR UPDATE}, so the
 * movement and a concurrent close serialize, and the expected cash of the session already subtracts the movement without changing
 * the formula of the close. The expected cash never goes below zero.
 */
public interface CashRefunds {

    /**
     * Records the movement {@code refund_out} of {@code amount} in the open session of the cashier of {@code actor}. The cashier is
     * the actor, never a member of a request: another cashier's session is never touched.
     *
     * @param requestId the request, for the audit entry
     * @param refundId the refund that claims the movement; it makes the movement idempotent
     * @return the session and the movement, or empty when the cashier has no open session
     * @throws IllegalStateException when no transaction is active
     * @throws RuntimeException the cashbox error {@code cash-expected-negative} when the expected cash would end below zero
     */
    Optional<RefundOut> recordRefundOut(AuthenticatedActor actor, UUID requestId, UUID refundId, Money amount);

    /** The movement a cash refund left and the session it left it in. */
    record RefundOut(UUID sessionId, UUID movementId) {

        public RefundOut {
            Objects.requireNonNull(sessionId, "sessionId");
            Objects.requireNonNull(movementId, "movementId");
        }
    }
}
