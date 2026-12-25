package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvalidInvoiceVoidValueException;
import com.confia.invoicing.domain.InvoiceVoidStatus;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Reads the void requests of the institution of the actor (docs/cortes/invoicing-invoice-voids.md): one by identifier, or a page of
 * them, optionally of one status or one invoice. The status is derived from the decision and from the clock of the database (a request
 * nobody decided is {@code EXPIRED} after 72 hours). The institution is the one of the actor, never a member of a request; a request of
 * another institution is as absent as one that does not exist, and so is the request about the invoice of a payment out of the reach of
 * the actor (a cashier reads only those of the payments it registered). Both reads are read-only transactions and write nothing.
 */
public final class ViewInvoiceVoidRequests {

    private final TransactionRunner transactionRunner;
    private final InvoiceVoidRepository voids;
    private final InvoiceablePayments payments;

    public ViewInvoiceVoidRequests(TransactionRunner transactionRunner, InvoiceVoidRepository voids,
            InvoiceablePayments payments) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.voids = Objects.requireNonNull(voids, "voids");
        this.payments = Objects.requireNonNull(payments, "payments");
    }

    /** @throws ResourceNotFoundException when the request is not in the institution of the actor or out of its reach */
    public InvoiceVoidRequestView get(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()), () -> {
            InvoiceVoidFile file = voids.find(institution, id)
                    .filter(found -> payments.canRead(actor, institution, found.paymentId()))
                    .orElseThrow(ResourceNotFoundException::new);
            return InvoiceVoidRequestView.of(file, voids.databaseNow());
        });
    }

    /**
     * One page of the void requests, the newest first unless the sort says otherwise.
     *
     * @param status only the requests with this derived status, or {@code null} for every one
     * @param invoiceId only the requests about this invoice, or {@code null} for every one
     * @throws com.confia.invoicing.domain.InvalidCaiRangeValueException when the page, the size or the sort is out of range
     * @throws InvalidInvoiceVoidValueException when the status is not exactly one of the four uppercase values
     */
    public Page<InvoiceVoidRequestView> list(AuthenticatedActor actor, String requestId, int page, int size, String sort,
            String status, UUID invoiceId) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        PageRequest request = PageRequest.of(page, size, sort, InvoiceVoidFilter.SORT_FIELDS, "requestedAt", false);
        String wanted = status == null ? null : statusOf(status);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()), () -> {
            Instant now = voids.databaseNow();
            InvoiceVoidFilter filter = new InvoiceVoidFilter(wanted, invoiceId,
                    payments.restrictedTo(actor, institution).orElse(null));
            return voids.list(institution, request, filter, now).map(file -> InvoiceVoidRequestView.of(file, now));
        });
    }

    private static String statusOf(String status) {
        try {
            return InvoiceVoidStatus.valueOf(status).name();
        } catch (IllegalArgumentException e) {
            throw new InvalidInvoiceVoidValueException();
        }
    }
}
