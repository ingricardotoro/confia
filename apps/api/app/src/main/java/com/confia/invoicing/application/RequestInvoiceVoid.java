package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvoiceVoidReason;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The request to void an invoice (docs/cortes/invoicing-invoice-voids.md; INV-25, INV-26, INV-28): a person asks, with a reason, and
 * ANOTHER person decides later ({@link DecideInvoiceVoid}). The request writes nothing in the ledger and does not touch the invoice: it
 * is a record, with its Idempotency-Key and its audit entry, in ONE database transaction opened by the transactional component at its
 * default isolation, {@code READ COMMITTED}.
 *
 * <p>The row of the invoice is locked first ({@code FOR UPDATE}), the one lock a request, a decision and a credit note all take, so they
 * take turns; the pending requests and the credit notes of the invoice are read after it. The rules (an issued invoice without credit
 * notes, on the Honduras day of its issuance, with no other request pending) are the ones of {@link InvoiceVoidRequest#open}; this
 * class does not repeat them. The time of the request is the clock of the database, never the one of the machine (V56 trusts the value
 * it is given, so the use case gives it the database's own).
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the request with the hash of what it asked, which includes the actor: the same
 * key and the same request answer the same void request, the same key and another request is refused. The institution and the person who
 * asks are those of the actor, never members of a request. The reason text may name a person: it lives in the request only and the
 * audit entry carries the CODE of the reason.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (risk R02): the catalog of reasons, the same-day limit and the 72 hours.
 */
public final class RequestInvoiceVoid {

    private final TransactionRunner transactionRunner;
    private final InvoiceVoidRepository voids;
    private final InvoiceablePayments payments;
    private final AuditLogWriter auditLogWriter;

    public RequestInvoiceVoid(TransactionRunner transactionRunner, InvoiceVoidRepository voids, InvoiceablePayments payments,
            AuditLogWriter auditLogWriter) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.voids = Objects.requireNonNull(voids, "voids");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
    }

    /**
     * Requests the void of the invoice, or answers the request this same call already made.
     *
     * @param reason the code of the reason of the catalog
     * @param reasonText the words of the person, from 20 to 500 characters once stripped
     * @throws com.confia.invoicing.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws com.confia.invoicing.domain.InvoiceVoidReasonInvalidException when the reason or its text is not valid
     * @throws ResourceNotFoundException when the invoice is not in the institution of the actor or out of its reach
     * @throws com.confia.invoicing.domain.FiscalDocumentAlreadyVoidedException when the invoice is voided
     * @throws com.confia.invoicing.domain.InvoiceHasCreditNotesException when the invoice is credited or has credit notes
     * @throws com.confia.invoicing.domain.InvoiceVoidWindowClosedException when the Honduras day of the issuance has passed
     * @throws com.confia.invoicing.domain.InvoiceVoidPendingExistsException when another request of the invoice is pending
     */
    public InvoiceVoidRequestView request(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID invoiceId,
            String reason, String reasonText) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(invoiceId, "invoiceId");
        UUID auditRequestId = InvoiceRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = InvoiceRequests.key(idempotencyKey);
        InvoiceVoidReason because = InvoiceVoidReason.parse(reason);
        String text = reasonText == null ? null : reasonText.strip();
        String hash = InvoiceRequests.hash("void-request", actor.accountId(), invoiceId, because.code(),
                text == null ? "-" : text.length() + ":" + text);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, invoiceId, because, text, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, invoiceId, because, text, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private InvoiceVoidRequestView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID invoiceId, InvoiceVoidReason reason, String text, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<InvoiceVoidFile> replay = voids.findByRequestKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(replay.get(), hash);
            }
            InvoiceVoidRepository.LockedInvoice locked = voids.lockInvoice(institution, invoiceId)
                    .orElseThrow(ResourceNotFoundException::new);
            // The reach of the payment is the reach of its invoice: a cashier asks only for the invoices of its own payments.
            if (!payments.canRead(actor, institution, locked.paymentId())) {
                throw new ResourceNotFoundException();
            }
            // Under the lock: what another request committed while this waited is seen now.
            Optional<InvoiceVoidFile> underLock = voids.findByRequestKey(institution, key);
            if (underLock.isPresent()) {
                return answerReplay(underLock.get(), hash);
            }
            Instant now = voids.databaseNow();
            List<InvoiceVoidRequest> earlier = voids.requestsOf(institution, invoiceId);
            InvoiceVoidRequest request = InvoiceVoidRequest.open(UUID.randomUUID(), locked.invoice(), reason, text,
                    actor.accountId(), now, earlier);
            voids.insertRequest(institution, request, key, hash);
            InvoiceVoidRequestView view = InvoiceVoidRequestView.of(new InvoiceVoidFile(request, locked.number(),
                    locked.paymentId(), locked.invoice().issuedBy(), hash, null), now);
            auditLogWriter.append(InvoicingAudit.voidRequested(actor, auditRequestId, view));
            return view;
        });
    }

    private InvoiceVoidRequestView answerReplay(InvoiceVoidFile stored, String hash) {
        if (!stored.askedBy(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        return InvoiceVoidRequestView.of(stored, voids.databaseNow());
    }
}
