package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import com.confia.invoicing.domain.VoidableInvoice;
import com.confia.kernel.InstitutionId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the void requests and their decisions (docs/cortes/invoicing-invoice-voids.md). It inserts and reads: there is no
 * operation that updates or deletes a request or a decision, and the database refuses both to every role. The status of the invoice
 * moves in {@link FiscalDocumentRepository#markVoided}, in the transaction of the decision.
 */
public interface InvoiceVoidRepository {

    /**
     * The clock of the database ({@code clock_timestamp()}), the only source of the time of a request and of a decision: the triggers of
     * the database compare the day and the 72 hours with that same clock, so the use case never asks the clock of the machine it runs on.
     */
    Instant databaseNow();

    /**
     * The invoice read and LOCKED ({@code SELECT ... FOR UPDATE} on its row, held until the end of the transaction), with whether credit
     * notes of it exist read after the lock. The request, the decision and a credit note all lock this one row, so they take turns.
     * Empty when it is not an invoice of the institution.
     */
    Optional<LockedInvoice> lockInvoice(InstitutionId institution, UUID invoiceId);

    /** The void request with this identifier, with its decision, if any. */
    Optional<InvoiceVoidFile> find(InstitutionId institution, UUID requestId);

    /** The void request that was stored under this Idempotency-Key. */
    Optional<InvoiceVoidFile> findByRequestKey(InstitutionId institution, String requestKey);

    /** The void request whose decision was stored under this Idempotency-Key. */
    Optional<InvoiceVoidFile> findByDecisionKey(InstitutionId institution, String decisionKey);

    /** The void requests of an invoice, decided or not, the newest first. */
    List<InvoiceVoidRequest> requestsOf(InstitutionId institution, UUID invoiceId);

    /** The latest void request of an invoice, if any. */
    Optional<InvoiceVoidFile> latestOf(InstitutionId institution, UUID invoiceId);

    /** One page of the void requests, the newest first unless the sort says otherwise; the status is derived at {@code now}. */
    Page<InvoiceVoidFile> list(InstitutionId institution, PageRequest request, InvoiceVoidFilter filter, Instant now);

    /**
     * Stores the request with the Idempotency-Key and the hash of what it asked.
     *
     * @throws RequestKeyTakenException when the key was taken by another request
     */
    void insertRequest(InstitutionId institution, InvoiceVoidRequest request, String requestKey, String requestHash);

    /**
     * Stores the decision with its Idempotency-Key and the hash of what it asked.
     *
     * @throws RequestKeyTakenException when the key was taken by another request
     * @throws com.confia.invoicing.domain.InvoiceVoidRequestDecidedException when the database refuses it because the request was
     *         decided or the invoice is no longer what an approval needs
     */
    void insertDecision(InstitutionId institution, InvoiceVoidDecision decision, String requestKey, String requestHash);

    /** The invoice as it was locked: what the domain needs of it, the payment it was issued for and its number. */
    record LockedInvoice(VoidableInvoice invoice, UUID paymentId, String number) {
    }
}
