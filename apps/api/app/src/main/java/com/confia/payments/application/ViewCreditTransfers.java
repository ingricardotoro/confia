package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.CreditTransferRepository.TransferFile;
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
 * The requests to transfer credit to a sibling, so that the screen can list them and show one with its decision and the pairs it paid
 * (docs/cortes/payments-credit-transfer.md). Reads only, in a read-only transaction of the institution of the actor: a request of
 * another institution looks the same as one that does not exist. The status of each request is derived here, at the instant of the
 * clock, from its decision and from the 72 hours.
 */
public final class ViewCreditTransfers {

    private final TransactionRunner transactionRunner;
    private final CreditTransferRepository transfers;
    private final CreditTransferViews views;
    private final Clock clock;

    public ViewCreditTransfers(TransactionRunner transactionRunner, CreditTransferRepository transfers, StudentDirectory students,
            PayableCharges charges, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.transfers = Objects.requireNonNull(transfers, "transfers");
        this.views = new CreditTransferViews(students, charges, transfers);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** One page of the requests, narrowed by status and student, newest first unless the sort says otherwise. */
    public Page<CreditTransferView> list(AuthenticatedActor actor, String requestId, TransferFilter filter, PageRequest page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(page, "page");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    Instant now = clock.instant();
                    Page<TransferFile> found = transfers.list(institution, filter, page, now);
                    List<CreditTransferView> shown = views.views(institution, found.items(), now);
                    return new Page<>(shown, found.total(), found.page(), found.size());
                });
    }

    /**
     * The request with its decision.
     *
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     */
    public CreditTransferView get(AuthenticatedActor actor, String requestId, UUID transferId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(transferId, "transferId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    TransferFile file = transfers.find(institution, transferId).orElseThrow(ResourceNotFoundException::new);
                    return views.of(institution, file.request(), file.decision(), clock.instant());
                });
    }
}
