package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import com.confia.kernel.InstitutionId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * An in-memory {@link InvoiceVoidRepository} that, like the database, refuses a request key or a decision key already in use, hands out
 * the clock the test sets as the clock of the database, and remembers the order of what was done to it ({@link #events}), so a test can
 * tell that the invoice was locked before anything was decided.
 */
final class InMemoryInvoiceVoids implements InvoiceVoidRepository {

    private record Row(InstitutionId institution, InvoiceVoidRequest request, String number, UUID paymentId, UUID issuedBy,
            String requestKey, String requestHash, String decisionKey, String decisionHash) {

        InvoiceVoidFile file() {
            return new InvoiceVoidFile(request, number, paymentId, issuedBy, requestHash, decisionHash);
        }
    }

    /** The clock of the database. */
    Instant now;
    final List<String> events = new ArrayList<>();
    final Map<UUID, LockedInvoice> invoices = new LinkedHashMap<>();
    /** Invoices whose lock a test wants refused, as if they belonged to another institution. */
    private final Map<UUID, Row> rows = new LinkedHashMap<>();
    /** When set, the next insert of a request or a decision finds its key taken by a concurrent writer first. */
    boolean loseTheNextRace;

    InMemoryInvoiceVoids(Instant now) {
        this.now = now;
    }

    @Override
    public Instant databaseNow() {
        return now;
    }

    @Override
    public Optional<LockedInvoice> lockInvoice(InstitutionId institution, UUID invoiceId) {
        events.add("lock");
        return Optional.ofNullable(invoices.get(invoiceId));
    }

    @Override
    public Optional<InvoiceVoidFile> find(InstitutionId institution, UUID requestId) {
        return Optional.ofNullable(rows.get(requestId)).filter(row -> row.institution().equals(institution)).map(Row::file);
    }

    @Override
    public Optional<InvoiceVoidFile> findByRequestKey(InstitutionId institution, String requestKey) {
        return rows.values().stream().filter(row -> row.institution().equals(institution) && row.requestKey().equals(requestKey))
                .map(Row::file).findFirst();
    }

    @Override
    public Optional<InvoiceVoidFile> findByDecisionKey(InstitutionId institution, String decisionKey) {
        return rows.values().stream().filter(row -> row.institution().equals(institution) && decisionKey.equals(row.decisionKey()))
                .map(Row::file).findFirst();
    }

    @Override
    public List<InvoiceVoidRequest> requestsOf(InstitutionId institution, UUID invoiceId) {
        return rows.values().stream().filter(row -> row.request().invoiceId().equals(invoiceId)).map(Row::request).toList();
    }

    @Override
    public Optional<InvoiceVoidFile> latestOf(InstitutionId institution, UUID invoiceId) {
        return rows.values().stream().filter(row -> row.request().invoiceId().equals(invoiceId))
                .max(Comparator.comparing(row -> row.request().requestedAt())).map(Row::file);
    }

    @Override
    public Page<InvoiceVoidFile> list(InstitutionId institution, PageRequest request, InvoiceVoidFilter filter, Instant at) {
        List<InvoiceVoidFile> matching = rows.values().stream().filter(row -> row.institution().equals(institution))
                .map(Row::file)
                .filter(file -> filter.status() == null || file.request().status(at).name().equals(filter.status()))
                .filter(file -> filter.invoiceId() == null || file.request().invoiceId().equals(filter.invoiceId()))
                .filter(file -> filter.readablePayments() == null || filter.readablePayments().contains(file.paymentId()))
                .sorted(Comparator.comparing((InvoiceVoidFile file) -> file.request().requestedAt()).reversed()).toList();
        return new Page<>(matching, matching.size(), request.page(), request.size());
    }

    @Override
    public void insertRequest(InstitutionId institution, InvoiceVoidRequest request, String requestKey, String requestHash) {
        events.add("insertRequest");
        if (loseTheNextRace || findByRequestKey(institution, requestKey).isPresent()) {
            loseTheNextRace = false;
            throw new RequestKeyTakenException();
        }
        LockedInvoice invoice = invoices.get(request.invoiceId());
        rows.put(request.id(), new Row(institution, request, invoice.number(), invoice.paymentId(), invoice.invoice().issuedBy(),
                requestKey, requestHash, null, null));
    }

    @Override
    public void insertDecision(InstitutionId institution, InvoiceVoidDecision decision, String requestKey, String requestHash) {
        events.add("insertDecision");
        if (loseTheNextRace || findByDecisionKey(institution, requestKey).isPresent()) {
            loseTheNextRace = false;
            throw new RequestKeyTakenException();
        }
        Row row = rows.get(decision.requestId());
        rows.put(row.request().id(), new Row(institution, row.request().decided(decision), row.number(), row.paymentId(),
                row.issuedBy(), row.requestKey(), row.requestHash(), requestKey, requestHash));
    }

    /** What the request of the test left stored, as a count of requests and of decisions. */
    String counts() {
        long decisions = rows.values().stream().filter(row -> row.decisionKey() != null).count();
        return rows.size() + ":" + decisions;
    }
}
