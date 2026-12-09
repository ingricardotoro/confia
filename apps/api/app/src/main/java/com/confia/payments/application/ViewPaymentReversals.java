package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.application.PaymentReversalRepository.ReversalFile;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The requests for the reversal of a payment, so that the inbox can list them and the detail can show one with its decision. Reads
 * only, in a read-only transaction of the institution of the actor: a request of another institution looks the same as one that does
 * not exist, and so does one for a payment out of the reach of the reader (a cashier reads only the payments it registered). The
 * status of each request is derived here, at the instant of the clock, from its decision and from the 72 hours.
 */
public final class ViewPaymentReversals {

    private final TransactionRunner transactionRunner;
    private final PaymentReversalRepository reversals;
    private final ScopedPayments scoped;
    private final PaymentScope scope;
    private final PaymentReversalViews views;
    private final Clock clock;

    public ViewPaymentReversals(TransactionRunner transactionRunner, PaymentReversalRepository reversals,
            PaymentRepository payments, StudentDirectory students, PaymentScope scope, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.reversals = Objects.requireNonNull(reversals, "reversals");
        this.scoped = new ScopedPayments(payments, scope);
        this.scope = Objects.requireNonNull(scope, "scope");
        this.views = new PaymentReversalViews(students);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** One page of the requests, narrowed by status and student, newest first unless the sort says otherwise. */
    public Page<PaymentReversalView> list(AuthenticatedActor actor, String requestId, ReversalFilter filter,
            PageRequest page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(page, "page");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    ReversalFilter effective = scope.readsEveryPayment(actor) ? filter
                            : filter.onlyRegisteredBy(actor.accountId());
                    Instant now = clock.instant();
                    Page<ReversalFile> found = reversals.list(institution, effective, page, now);
                    List<PaymentReversalView> shown = views.views(institution, found.items(), now);
                    return new Page<>(shown, found.total(), found.page(), found.size());
                });
    }

    /** The request with its decision. */
    public PaymentReversalView get(AuthenticatedActor actor, String requestId, UUID reversalId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(reversalId, "reversalId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    ReversalFile file = reversals.find(institution, reversalId).orElseThrow(ResourceNotFoundException::new);
                    scoped.find(actor, institution, file.request().paymentId()).orElseThrow(ResourceNotFoundException::new);
                    return views.of(institution, file.request(), file.decision(), clock.instant());
                });
    }
}
