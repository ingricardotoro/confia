package com.confia.invoicing.application;

import com.confia.invoicing.domain.FiscalDocument;
import com.confia.kernel.InstitutionId;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the fiscal documents of an institution. It inserts and reads: there is no operation that updates or deletes, and
 * the database refuses both to every role (INV-25). Money crosses it only through the converter of the amount columns.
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

    Optional<InvoiceView> findById(InstitutionId institution, UUID id);

    /** The invoice issued for the payment, if any. */
    Optional<InvoiceView> findByPayment(InstitutionId institution, UUID paymentId);

    /** The invoice stored under this Idempotency-Key, with the hash of what that request asked. */
    Optional<StoredInvoice> findByRequestKey(InstitutionId institution, String requestKey);

    Page<InvoiceSummary> list(InstitutionId institution, PageRequest request, InvoiceFilter filter);

    /** An invoice with the hash of the request that issued it. */
    record StoredInvoice(InvoiceView invoice, String requestHash) {

        public boolean answers(String hash) {
            return requestHash.equals(hash);
        }
    }
}
