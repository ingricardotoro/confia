package com.confia.payments.application.api;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.shared.security.AuthenticatedActor;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Output port through which {@code invoicing} reads the payment it is about to invoice (docs/cortes/invoicing-invoice-issuance.md).
 * It runs inside the transaction of the caller and answers under the same object-level scope as every other read of a payment: a
 * cashier reaches only the payments it registered, and a payment out of that reach is as absent as one of another institution.
 */
public interface InvoiceablePayments {

    /**
     * The payment, read and locked until the end of the transaction ({@code SELECT ... FOR UPDATE} on its row), so that the issuance
     * of its invoice and a reversal of it take turns. Empty when it is not in the institution of the actor or out of the reach of
     * the actor.
     */
    Optional<PaymentFacts> lockForInvoicing(AuthenticatedActor actor, InstitutionId institutionId, UUID paymentId);

    /**
     * Whether the actor may read the payment, under the same scope as every read of a payment: a cashier reads only the payments it
     * registered, the roles that supervise the money read them all. A payment of another institution is never readable.
     */
    boolean canRead(AuthenticatedActor actor, InstitutionId institutionId, UUID paymentId);

    /**
     * The payment as it is, read WITHOUT taking its lock, under the same reach as every read of a payment: what a credit note needs to
     * know of the payment its invoice was issued for (the student). Empty when it is not in the institution of the actor or out of its
     * reach.
     */
    Optional<PaymentFacts> find(AuthenticatedActor actor, InstitutionId institutionId, UUID paymentId);

    /**
     * The payments the actor may read, or empty when it may read every payment of the institution (no restriction). A cashier gets the
     * identifiers of the payments it registered.
     */
    Optional<Set<UUID>> restrictedTo(AuthenticatedActor actor, InstitutionId institutionId);

    /**
     * What an invoice needs of a payment.
     *
     * @param guardianId the guardian who paid, or {@code null} when the payment names none
     * @param status the lowercase status code: {@code declared}, {@code confirmed}, {@code rejected} or {@code reversed}
     * @param allocations what was applied to each charge, in the order it was made; empty while the payment is not confirmed
     */
    record PaymentFacts(UUID id, UUID studentId, UUID guardianId, String status, Money amount,
            List<Allocation> allocations) {

        public static final String CONFIRMED = "confirmed";

        public PaymentFacts {
            allocations = List.copyOf(allocations);
        }

        public boolean isConfirmed() {
            return CONFIRMED.equals(status);
        }
    }

    /** The part of a payment applied to one charge. */
    record Allocation(UUID chargeId, Money amount) {
    }
}
