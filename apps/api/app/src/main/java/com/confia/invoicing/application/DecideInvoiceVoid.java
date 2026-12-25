package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The decision on a request to void an invoice (docs/cortes/invoicing-invoice-voids.md; INV-25, INV-26, INV-28): another person approves
 * it, and then in ONE database transaction the decision is inserted and the invoice moves {@code issued} to {@code voided}; or rejects
 * it and the invoice stays as it is. Voiding posts NOTHING to the ledger: issuing the invoice posted nothing, so there is nothing to
 * undo. The invoice is never edited beyond its status, and the number it consumed is never reused.
 *
 * <p>The lock order of the slice note ("Bloqueos"), at the default isolation {@code READ COMMITTED}: (1) the key is looked up; (2) the
 * request is read, so what is not in the institution of the actor is absent; (3) the row of the invoice is locked {@code FOR UPDATE}, the
 * one lock a request, a decision and a credit note take, so two approvals of one request, or an approval and a credit note, take turns;
 * (4) under the lock the key, the request and the invoice are read again, so what another transaction committed while this waited is
 * seen now, and the rules of the domain run on what is read (another person from the issuer and from the requester, nobody decided, within
 * 72 hours, the invoice still issued without credit notes, on the day it was issued). The database repeats the rules in triggers.
 *
 * <p>The time of the decision is the clock of the database. The {@code Idempotency-Key} is stored permanently on the decision with the
 * hash of what it asked, which includes the actor and whether it approves or rejects. The body can run twice (retry) and produces no
 * effect outside the transaction.
 */
public final class DecideInvoiceVoid {

    private final TransactionRunner transactionRunner;
    private final InvoiceVoidRepository voids;
    private final FiscalDocumentRepository documents;
    private final InvoiceablePayments payments;
    private final AuditLogWriter auditLogWriter;

    public DecideInvoiceVoid(TransactionRunner transactionRunner, InvoiceVoidRepository voids, FiscalDocumentRepository documents,
            InvoiceablePayments payments, AuditLogWriter auditLogWriter) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.voids = Objects.requireNonNull(voids, "voids");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
    }

    /**
     * Approves the request: the invoice becomes voided.
     *
     * @throws com.confia.invoicing.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the request is not in the institution of the actor or out of its reach
     * @throws com.confia.invoicing.domain.InvoiceVoidRequestDecidedException when it was approved or rejected before
     * @throws com.confia.invoicing.domain.InvoiceVoidRequestExpiredException when more than 72 hours passed since the request
     * @throws com.confia.invoicing.domain.InvoiceVoidIssuerDecidesException when the actor issued the invoice
     * @throws com.confia.invoicing.domain.InvoiceVoidRequesterDecidesException when the actor made the request
     * @throws com.confia.invoicing.domain.FiscalDocumentAlreadyVoidedException when the invoice is voided
     * @throws com.confia.invoicing.domain.InvoiceHasCreditNotesException when the invoice is credited or has credit notes
     * @throws com.confia.invoicing.domain.InvoiceVoidWindowClosedException when the Honduras day of the issuance has passed
     */
    public InvoiceVoidRequestView approve(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID voidRequestId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(voidRequestId, "voidRequestId");
        return decide(actor, requestId, idempotencyKey, true, voidRequestId);
    }

    /**
     * Rejects the request: the invoice stays as it is. A rejection is not tied to the day of the invoice, only to the 72 hours.
     *
     * @throws com.confia.invoicing.domain.InvoiceVoidRequestDecidedException when it was approved or rejected before
     * @throws com.confia.invoicing.domain.InvoiceVoidRequestExpiredException when more than 72 hours passed since the request
     * @throws com.confia.invoicing.domain.InvoiceVoidIssuerDecidesException when the actor issued the invoice
     * @throws com.confia.invoicing.domain.InvoiceVoidRequesterDecidesException when the actor made the request
     */
    public InvoiceVoidRequestView reject(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID voidRequestId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(voidRequestId, "voidRequestId");
        return decide(actor, requestId, idempotencyKey, false, voidRequestId);
    }

    private InvoiceVoidRequestView decide(AuthenticatedActor actor, String requestId, String idempotencyKey, boolean approves,
            UUID voidRequestId) {
        UUID auditRequestId = InvoiceRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = InvoiceRequests.key(idempotencyKey);
        String hash = InvoiceRequests.hash(approves ? "void-approve" : "void-reject", actor.accountId(), voidRequestId);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, approves, voidRequestId);
        } catch (RequestKeyTakenException lostTheRace) {
            try {
                return attempt(actor, auditRequestId, institution, key, hash, approves, voidRequestId);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private InvoiceVoidRequestView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, boolean approves, UUID voidRequestId) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<InvoiceVoidFile> replay = voids.findByDecisionKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(replay.get(), hash);
            }
            InvoiceVoidFile seen = voids.find(institution, voidRequestId).orElseThrow(ResourceNotFoundException::new);
            // The reach of the payment is the reach of its invoice.
            if (!payments.canRead(actor, institution, seen.paymentId())) {
                throw new ResourceNotFoundException();
            }
            InvoiceVoidRepository.LockedInvoice locked = voids.lockInvoice(institution, seen.request().invoiceId())
                    .orElseThrow(ResourceNotFoundException::new);
            // Under the lock: a decision, a credit note or a key that committed while this waited is seen now.
            Optional<InvoiceVoidFile> underLock = voids.findByDecisionKey(institution, key);
            if (underLock.isPresent()) {
                return answerReplay(underLock.get(), hash);
            }
            InvoiceVoidFile file = voids.find(institution, voidRequestId).orElseThrow(ResourceNotFoundException::new);
            Instant now = voids.databaseNow();
            InvoiceVoidDecision decision = approves
                    ? file.request().approve(UUID.randomUUID(), locked.invoice(), actor.accountId(), now)
                    : file.request().reject(UUID.randomUUID(), locked.invoice(), actor.accountId(), now);
            voids.insertDecision(institution, decision, key, hash);
            if (decision.approved()) {
                documents.markVoided(institution, locked.invoice().id());
            }
            InvoiceVoidRequestView view = InvoiceVoidRequestView.of(file.decided(decision, hash), now);
            auditLogWriter.append(decision.approved() ? InvoicingAudit.voidApproved(actor, auditRequestId, view)
                    : InvoicingAudit.voidRejected(actor, auditRequestId, view));
            return view;
        });
    }

    private InvoiceVoidRequestView answerReplay(InvoiceVoidFile stored, String hash) {
        if (!stored.decidedBy(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        return InvoiceVoidRequestView.of(stored, voids.databaseNow());
    }
}
