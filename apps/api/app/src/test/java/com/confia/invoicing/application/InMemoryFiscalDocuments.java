package com.confia.invoicing.application;

import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import com.confia.kernel.InstitutionId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * An in-memory port that, like the database, refuses a second invoice for a payment and a request key already in use, and keeps the
 * documents as they were stored (they are never changed). It also remembers what was handed to it for the protected RTN.
 */
final class InMemoryFiscalDocuments implements FiscalDocumentRepository {

    record Stored(InstitutionId institution, FiscalDocument document, InvoiceView view, String receiverRtnEncrypted,
            String requestKey, String requestHash) {
    }

    final Map<UUID, Stored> rows = new LinkedHashMap<>();

    /** The invoices a decision moved to voided, in order. */
    final java.util.List<UUID> voided = new java.util.ArrayList<>();

    @Override
    public void insert(InstitutionId institution, FiscalDocument document, String contentHash, String receiverRtnEncrypted,
            String requestKey, String requestHash) {
        for (Stored other : rows.values()) {
            if (other.institution().equals(institution) && other.requestKey().equals(requestKey)) {
                throw new RequestKeyTakenException();
            }
            if (other.institution().equals(institution) && other.document().paymentId().equals(document.paymentId())) {
                throw new PaymentAlreadyInvoicedException();
            }
        }
        rows.put(document.id(), new Stored(institution, document, InvoiceView.of(document, contentHash),
                receiverRtnEncrypted, requestKey, requestHash));
    }

    @Override
    public Optional<InvoiceView> findById(InstitutionId institution, UUID id) {
        return Optional.ofNullable(rows.get(id)).filter(row -> row.institution().equals(institution))
                .map(Stored::view);
    }

    @Override
    public Optional<InvoiceView> findByPayment(InstitutionId institution, UUID paymentId) {
        return rows.values().stream().filter(row -> row.institution().equals(institution)
                && row.document().paymentId().equals(paymentId)).map(Stored::view).findFirst();
    }

    @Override
    public Optional<StoredInvoice> findByRequestKey(InstitutionId institution, String requestKey) {
        return rows.values().stream().filter(row -> row.institution().equals(institution)
                && row.requestKey().equals(requestKey)).map(row -> new StoredInvoice(row.view(), row.requestHash()))
                .findFirst();
    }

    @Override
    public Optional<com.confia.invoicing.domain.CreditableInvoice> lockCreditable(InstitutionId institution, UUID invoiceId) {
        throw new UnsupportedOperationException("the issuance of an invoice reads no credit note");
    }

    @Override
    public Optional<InvoiceBasis> basisOf(InstitutionId institution, UUID invoiceId) {
        throw new UnsupportedOperationException("the issuance of an invoice reads no credit note");
    }

    @Override
    public Map<UUID, com.confia.invoicing.domain.PreviouslyCredited> creditedOfCharges(InstitutionId institution,
            java.util.Collection<UUID> chargeIds) {
        throw new UnsupportedOperationException("the issuance of an invoice reads no credit note");
    }

    @Override
    public void insertCreditNote(InstitutionId institution, com.confia.invoicing.domain.CreditNote note, String contentHash,
            String receiverRtnEncrypted, String requestKey, String requestHash) {
        throw new UnsupportedOperationException("the issuance of an invoice writes no credit note");
    }

    @Override
    public void markCredited(InstitutionId institution, UUID invoiceId) {
        throw new UnsupportedOperationException("the issuance of an invoice writes no credit note");
    }

    @Override
    public void markVoided(InstitutionId institution, UUID invoiceId) {
        voided.add(invoiceId);
    }

    @Override
    public Optional<CreditNoteView> findCreditNote(InstitutionId institution, UUID id) {
        return Optional.empty();
    }

    @Override
    public Optional<StoredCreditNote> findCreditNoteByRequestKey(InstitutionId institution, String requestKey) {
        return Optional.empty();
    }

    @Override
    public List<CreditNoteSummary> creditNotesOf(InstitutionId institution, UUID invoiceId) {
        return List.of();
    }

    @Override
    public Page<InvoiceSummary> list(InstitutionId institution, PageRequest request, InvoiceFilter filter) {
        List<InvoiceSummary> all = new ArrayList<>(rows.values().stream()
                .filter(row -> row.institution().equals(institution))
                .filter(row -> filter.paymentId() == null || row.document().paymentId().equals(filter.paymentId()))
                .filter(row -> filter.readablePayments() == null
                        || filter.readablePayments().contains(row.document().paymentId()))
                .sorted(Comparator.comparing((Stored row) -> row.view().issuedAt()).reversed())
                .map(row -> new InvoiceSummary(row.view().id(), row.view().number(), row.view().status(),
                        row.view().issuedAt(), row.view().receiverName(), row.view().grandTotal(),
                        row.view().paymentId()))
                .toList());
        int from = (int) Math.min(request.offset(), all.size());
        int to = Math.min(from + request.size(), all.size());
        return new Page<>(all.subList(from, to), all.size(), request.page(), request.size());
    }
}
