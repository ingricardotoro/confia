package com.confia.invoicing.application;

import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.util.Objects;
import java.util.UUID;

/**
 * Reads an issued credit note of the institution of the actor (docs/cortes/invoicing-credit-notes.md). The institution is the one of
 * the actor, never a member of a request; a note of another institution is as absent as one that does not exist, and so is the note of a
 * payment out of the reach of the actor, with the same scope as every read of a payment. It is a read-only transaction and writes
 * nothing.
 */
public final class ViewCreditNotes {

    private final TransactionRunner transactionRunner;
    private final FiscalDocumentRepository documents;
    private final InvoiceablePayments payments;

    public ViewCreditNotes(TransactionRunner transactionRunner, FiscalDocumentRepository documents, InvoiceablePayments payments) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.payments = Objects.requireNonNull(payments, "payments");
    }

    /** @throws ResourceNotFoundException when the note is not in the institution of the actor or out of its reach */
    public CreditNoteView get(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()),
                () -> documents.findCreditNote(institution, id)
                        .filter(note -> payments.canRead(actor, institution, note.paymentId()))
                        .orElseThrow(ResourceNotFoundException::new));
    }
}
