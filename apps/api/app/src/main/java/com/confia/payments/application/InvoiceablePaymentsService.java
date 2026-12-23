package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.payments.domain.Payment;
import com.confia.payments.domain.PaymentAllocation;
import com.confia.shared.security.AuthenticatedActor;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The implementation of {@link InvoiceablePayments}: it checks the reach of the actor with the same scope as every read of a payment,
 * locks the row and translates the payment and its allocations to the plain types of the boundary. It adds no rule of its own and
 * writes nothing.
 */
public final class InvoiceablePaymentsService implements InvoiceablePayments {

    private final PaymentRepository payments;
    private final ScopedPayments scoped;
    private final PaymentScope scope;
    private final PaymentAllocationRepository allocations;

    public InvoiceablePaymentsService(PaymentRepository payments, PaymentAllocationRepository allocations,
            PaymentScope scope) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.scoped = new ScopedPayments(payments, scope);
        this.scope = Objects.requireNonNull(scope, "scope");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
    }

    @Override
    public boolean canRead(AuthenticatedActor actor, InstitutionId institutionId, UUID paymentId) {
        Objects.requireNonNull(actor, "actor");
        return scoped.find(actor, institutionId, paymentId).isPresent();
    }

    @Override
    public Optional<Set<UUID>> restrictedTo(AuthenticatedActor actor, InstitutionId institutionId) {
        Objects.requireNonNull(actor, "actor");
        if (scope.readsEveryPayment(actor)) {
            return Optional.empty();
        }
        return Optional.of(Set.copyOf(payments.findIdsRegisteredBy(institutionId, actor.accountId())));
    }

    @Override
    public Optional<PaymentFacts> find(AuthenticatedActor actor, InstitutionId institutionId, UUID paymentId) {
        Objects.requireNonNull(actor, "actor");
        return scoped.find(actor, institutionId, paymentId).map(payment -> factsOf(institutionId, payment));
    }

    @Override
    public Optional<PaymentFacts> lockForInvoicing(AuthenticatedActor actor, InstitutionId institutionId, UUID paymentId) {
        Objects.requireNonNull(actor, "actor");
        if (scoped.find(actor, institutionId, paymentId).isEmpty()) {
            return Optional.empty();
        }
        // Locked and read again: a reversal or a decision that committed while this waited is seen now.
        Optional<Payment> locked = payments.findForUpdate(institutionId, paymentId);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(factsOf(institutionId, locked.get()));
    }

    private PaymentFacts factsOf(InstitutionId institutionId, Payment payment) {
        List<Allocation> applied = allocations.findByPayment(institutionId, payment.id()).stream()
                .map((PaymentAllocation allocation) -> new Allocation(allocation.chargeId(), allocation.amount())).toList();
        return new PaymentFacts(payment.id(), payment.studentId(), payment.guardianId(), payment.status().code(),
                payment.amount(), applied);
    }
}
