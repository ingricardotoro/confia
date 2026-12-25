package com.confia.invoicing.application;

import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Reads the issued invoices of the institution of the actor (docs/cortes/invoicing-invoice-issuance.md): one by identifier, or a
 * page of them, optionally of one payment. The institution is the one of the actor, never a member of a request; an invoice of
 * another institution is as absent as one that does not exist, and so is the invoice of a payment out of the reach of the actor: a
 * cashier reads only the invoices of the payments it registered, with the same scope as every read of a payment (owner decision of
 * 2026-12-22), while accounting and the Super Administrator read all. Both reads are read-only transactions and write nothing.
 */
public final class ViewInvoices {

    /** The fields a list may be sorted by. */
    public static final Set<String> SORT_FIELDS = Set.of("issuedAt");

    private final TransactionRunner transactionRunner;
    private final FiscalDocumentRepository documents;
    private final InvoiceablePayments payments;
    private final InvoiceVoidRepository voids;

    public ViewInvoices(TransactionRunner transactionRunner, FiscalDocumentRepository documents,
            InvoiceablePayments payments, InvoiceVoidRepository voids) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.voids = Objects.requireNonNull(voids, "voids");
    }

    /**
     * The invoice with its latest void request, if it has one (decided or not, with its status derived at the clock of the database).
     *
     * @throws ResourceNotFoundException when the invoice is not in the institution of the actor
     */
    public InvoiceView get(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()),
                () -> {
                    InvoiceView invoice = documents.findById(institution, id)
                            // The reach of the payment is the reach of its invoice: a cashier reads only its own, and another one is absent.
                            .filter(found -> payments.canRead(actor, institution, found.paymentId()))
                            .orElseThrow(ResourceNotFoundException::new);
                    return voids.latestOf(institution, id)
                            .map(file -> invoice.withVoidRequest(InvoiceVoidRequestView.of(file, voids.databaseNow())))
                            .orElse(invoice);
                });
    }

    /**
     * One page of the invoices, the newest first unless the sort says otherwise.
     *
     * @param paymentId only the invoices issued for this payment, or {@code null} for every one
     */
    public Page<InvoiceSummary> list(AuthenticatedActor actor, String requestId, int page, int size, String sort,
            UUID paymentId) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        PageRequest request = PageRequest.of(page, size, sort, SORT_FIELDS, "issuedAt", false);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()),
                () -> documents.list(institution, request,
                        new InvoiceFilter(paymentId, payments.restrictedTo(actor, institution).orElse(null))));
    }
}
