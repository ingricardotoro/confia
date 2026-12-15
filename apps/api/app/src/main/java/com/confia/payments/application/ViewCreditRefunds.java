package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.application.CreditRefundRepository.RefundFile;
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
 * The requests to refund credit, so that the screen can list them and show one with its records and the reservation it holds
 * (docs/cortes/payments-credit-refund.md). Reads only, in a read-only transaction of the institution of the actor: a request of
 * another institution looks the same as one that does not exist. The status of each request is derived here, at the instant of the
 * clock, from its records and from the 72 hours.
 */
public final class ViewCreditRefunds {

    private final TransactionRunner transactionRunner;
    private final CreditRefundRepository refunds;
    private final CreditRefundViews views;
    private final Clock clock;

    public ViewCreditRefunds(TransactionRunner transactionRunner, CreditRefundRepository refunds, StudentDirectory students,
            Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.views = new CreditRefundViews(students, refunds);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** One page of the requests, narrowed by status and student, newest first unless the sort says otherwise. */
    public Page<CreditRefundView> list(AuthenticatedActor actor, String requestId, RefundFilter filter, PageRequest page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(page, "page");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    Instant now = clock.instant();
                    Page<RefundFile> found = refunds.list(institution, filter, page, now);
                    List<CreditRefundView> shown = views.views(institution, found.items(), now);
                    return new Page<>(shown, found.total(), found.page(), found.size());
                });
    }

    /**
     * The request with its records.
     *
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     */
    public CreditRefundView get(AuthenticatedActor actor, String requestId, UUID refundId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(refundId, "refundId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    RefundFile file = refunds.find(institution, refundId).orElseThrow(ResourceNotFoundException::new);
                    return views.of(institution, file, clock.instant());
                });
    }
}
