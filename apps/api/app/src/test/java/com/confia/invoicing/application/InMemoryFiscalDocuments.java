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
