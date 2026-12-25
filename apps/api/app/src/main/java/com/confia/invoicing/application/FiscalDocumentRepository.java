package com.confia.invoicing.application;

import com.confia.invoicing.domain.CreditNote;
import com.confia.invoicing.domain.CreditableInvoice;
import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.PreviouslyCredited;
import com.confia.kernel.InstitutionId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the fiscal documents of an institution. It inserts and reads: there is no operation that updates or deletes a
 * document, and the database refuses both to every role (INV-25). The one exception is the status of an invoice, which moves forward
 * once, {@code issued} to {@code credited}, together with its first credit note ({@link #markCredited}), or {@code issued} to {@code
 * voided}, together with the approval of its void request ({@link #markVoided}); the database proves that the note or the approval
 * exists. Money crosses it only through the converter of the amount columns.
 */
public interface FiscalDocumentRepository {

    /**
     * Stores the document with its lines in the transaction of the caller. The counter of its range has already been moved to its
     * number in the same transaction (the database refuses otherwise).
     *
     * @param receiverRtnEncrypted the RTN of the receiver, encrypted by column, or {@code null}
     * @param requestHash the SHA-256 of what the request asked, in lowercase hexadecimal
     * @throws RequestKeyTakenException when the Idempotency-Key was taken by another request
     * @throws com.confia.invoicing.domain.PaymentAlreadyInvoicedException when the payment already has an invoice
     */
    void insert(InstitutionId institution, FiscalDocument document, String contentHash, String receiverRtnEncrypted,
            String requestKey, String requestHash);

    /** The invoice with this identifier; a credit note is never answered here. */
    Optional<InvoiceView> findById(InstitutionId institution, UUID id);

    /** The invoice issued for the payment that is not voided, if any: a voided invoice frees its payment, so it is not answered here. */
    Optional<InvoiceView> findByPayment(InstitutionId institution, UUID paymentId);

    /** The invoice stored under this Idempotency-Key, with the hash of what that request asked. */
    Optional<StoredInvoice> findByRequestKey(InstitutionId institution, String requestKey);

    Page<InvoiceSummary> list(InstitutionId institution, PageRequest request, InvoiceFilter filter);

    // --- credit notes (docs/cortes/invoicing-credit-notes.md) ---

    /**
     * The invoice read and LOCKED ({@code SELECT ... FOR UPDATE} on its row, held until the end of the transaction) with what the credit
     * notes already issued credited of each of its lines, read after the lock so that a note another transaction committed while this
     * waited is counted (INV-29, under {@code READ COMMITTED}). Empty when it is not an invoice of the institution.
     */
    Optional<CreditableInvoice> lockCreditable(InstitutionId institution, UUID invoiceId);

    /**
     * The plain facts of the invoice a note repeats: the position of each of its lines by identifier of the line, and the receiver as it
     * was stored (the name and the encrypted RTN, {@code null} when the invoice has none).
     */
    Optional<InvoiceBasis> basisOf(InstitutionId institution, UUID invoiceId);

    /** What the credit notes of any invoice already credited of each charge (base, discount and tax); charges never credited are absent. */
    Map<UUID, PreviouslyCredited> creditedOfCharges(InstitutionId institution, Collection<UUID> chargeIds);

    /**
     * Stores the credit note with its lines. The counter of its credit-note range has already been moved to its number in the same
     * transaction, and the note names lines of its invoice, which the database checks together with INV-29 at commit.
     *
     * @throws RequestKeyTakenException when the Idempotency-Key was taken by another request
     */
    void insertCreditNote(InstitutionId institution, CreditNote note, String contentHash, String receiverRtnEncrypted,
            String requestKey, String requestHash);

    /** Moves the invoice from {@code issued} to {@code credited}; an invoice that is already credited stays so. */
    void markCredited(InstitutionId institution, UUID invoiceId);

    /**
     * Moves the invoice from {@code issued} to {@code voided}, in the transaction that wrote the approved decision of its void request
     * (the database refuses the move otherwise, V56).
     *
     * @throws com.confia.invoicing.domain.InvoiceVoidRequestDecidedException when the database refuses the move, or when there is no
     *         issued invoice of the institution to move (an invoice that is not issued is left as it is)
     */
    void markVoided(InstitutionId institution, UUID invoiceId);

    /** The credit note with this identifier; an invoice is never answered here. */
    Optional<CreditNoteView> findCreditNote(InstitutionId institution, UUID id);

    /** The credit note stored under this Idempotency-Key, with the hash of what that request asked. */
    Optional<StoredCreditNote> findCreditNoteByRequestKey(InstitutionId institution, String requestKey);

    /** The credit notes of an invoice, the oldest first. */
    List<CreditNoteSummary> creditNotesOf(InstitutionId institution, UUID invoiceId);

    /** An invoice with the hash of the request that issued it. */
    record StoredInvoice(InvoiceView invoice, String requestHash) {

        public boolean answers(String hash) {
            return requestHash.equals(hash);
        }
    }

    /** A credit note with the hash of the request that issued it. */
    record StoredCreditNote(CreditNoteView note, String requestHash) {

        public boolean answers(String hash) {
            return requestHash.equals(hash);
        }
    }

    /**
     * What a credit note repeats of its invoice: the receiver, and the position of each line of the invoice by the identifier the
     * database gave the line (a credit note names the line it credits by that identifier).
     *
     * @param receiverRtnEncrypted the stored RTN of the receiver, or {@code null}
     * @param number the formatted number of the invoice
     */
    record InvoiceBasis(UUID invoiceId, String number, String receiverName, String receiverRtnEncrypted,
            Map<UUID, Integer> lineNumbers) {

        public InvoiceBasis {
            lineNumbers = Map.copyOf(lineNumbers);
        }
    }
}
