package com.confia.invoicing.infrastructure;

import static confia.generated.jooq.tables.InvoicingFiscalDocument.INVOICING_FISCAL_DOCUMENT;
import static confia.generated.jooq.tables.InvoicingInvoiceVoidDecision.INVOICING_INVOICE_VOID_DECISION;
import static confia.generated.jooq.tables.InvoicingInvoiceVoidRequest.INVOICING_INVOICE_VOID_REQUEST;

import com.confia.invoicing.application.InvoiceVoidFile;
import com.confia.invoicing.application.InvoiceVoidFilter;
import com.confia.invoicing.application.InvoiceVoidRepository;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.PageRequest;
import com.confia.invoicing.domain.FiscalDocumentNumber;
import com.confia.invoicing.domain.FiscalDocumentStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.InvoiceVoidOutcome;
import com.confia.invoicing.domain.InvoiceVoidReason;
import com.confia.invoicing.domain.InvoiceVoidStatus;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import com.confia.invoicing.domain.VoidableInvoice;
import com.confia.kernel.InstitutionId;
import confia.generated.jooq.tables.records.InvoicingFiscalDocumentRecord;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SortField;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * The jOOQ adapter of {@link InvoiceVoidRepository} over {@code invoicing_invoice_void_request} and {@code
 * invoicing_invoice_void_decision}. It only inserts and reads: there is no statement that updates or deletes (the database refuses
 * both as well). The state of a request is derived from its decision and from the clock of the database, never stored, so the filter by
 * status is a condition over the decision and over the cutoff of 72 hours before the clock the caller read.
 */
public final class JooqInvoiceVoidRepository implements InvoiceVoidRepository {

    private final DSLContext dsl;

    public JooqInvoiceVoidRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Instant databaseNow() {
        // clock_timestamp() is the real time of the statement, not the start of the transaction: the triggers of V56 compare the day and
        // the 72 hours with that same clock.
        OffsetDateTime now = dsl.select(DSL.function("clock_timestamp", OffsetDateTime.class)).fetchOne(0, OffsetDateTime.class);
        return InvoicingWrites.fromDatabase(now);
    }

    @Override
    public Optional<LockedInvoice> lockInvoice(InstitutionId institution, UUID invoiceId) {
        Optional<InvoicingFiscalDocumentRecord> locked = dsl.selectFrom(INVOICING_FISCAL_DOCUMENT)
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(invoiceId))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code()))
                .forUpdate().fetchOptional();
        // The credit notes are read after the lock, so a note that committed while this waited is counted.
        return locked.map(invoice -> new LockedInvoice(new VoidableInvoice(invoice.getId(), FiscalDocumentType.INVOICE,
                statusOf(invoice.getStatus()), invoice.getIssuedBy(), InvoicingWrites.fromDatabase(invoice.getIssuedAt()),
                dsl.fetchExists(INVOICING_FISCAL_DOCUMENT, INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                        .and(INVOICING_FISCAL_DOCUMENT.ORIGINAL_DOCUMENT_ID.eq(invoiceId)))),
                invoice.getPaymentId(), numberOf(invoice.getEstablishmentCode(), invoice.getEmissionPointCode(),
                        invoice.getTypeCode(), invoice.getSequenceNumber())));
    }

    @Override
    public Optional<InvoiceVoidFile> find(InstitutionId institution, UUID requestId) {
        return files(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_INVOICE_VOID_REQUEST.ID.eq(requestId))).stream().findFirst();
    }

    @Override
    public Optional<InvoiceVoidFile> findByRequestKey(InstitutionId institution, String requestKey) {
        return files(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_INVOICE_VOID_REQUEST.REQUEST_KEY.eq(requestKey))).stream().findFirst();
    }

    @Override
    public Optional<InvoiceVoidFile> findByDecisionKey(InstitutionId institution, String decisionKey) {
        return files(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_INVOICE_VOID_DECISION.REQUEST_KEY.eq(decisionKey))).stream().findFirst();
    }

    @Override
    public List<InvoiceVoidRequest> requestsOf(InstitutionId institution, UUID invoiceId) {
        return files(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID.eq(invoiceId))).stream().map(InvoiceVoidFile::request).toList();
    }

    @Override
    public Optional<InvoiceVoidFile> latestOf(InstitutionId institution, UUID invoiceId) {
        return files(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID.eq(invoiceId))).stream().findFirst();
    }

    @Override
    public Page<InvoiceVoidFile> list(InstitutionId institution, PageRequest request, InvoiceVoidFilter filter, Instant now) {
        Condition scope = INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(institution.value());
        if (filter.invoiceId() != null) {
            scope = scope.and(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID.eq(filter.invoiceId()));
        }
        if (filter.readablePayments() != null) {
            scope = filter.readablePayments().isEmpty() ? scope.and(DSL.falseCondition())
                    : scope.and(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID.in(filter.readablePayments()));
        }
        if (filter.status() != null) {
            scope = scope.and(statusCondition(filter.status(), now));
        }
        long total = dsl.selectCount().from(joined()).where(scope).fetchOne(0, long.class);
        SortField<?> order = request.ascending() ? INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT.asc()
                : INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT.desc();
        List<InvoiceVoidFile> rows = dsl.select(columns()).from(joined()).where(scope)
                .orderBy(order, INVOICING_INVOICE_VOID_REQUEST.ID.asc())
                .limit(request.size()).offset(request.offset()).fetch(JooqInvoiceVoidRepository::fileOf);
        return new Page<>(rows, total, request.page(), request.size());
    }

    /** The status derived at {@code now}: a decision wins over the clock, and a request waits up to and including its 72nd hour. */
    private static Condition statusCondition(String status, Instant now) {
        OffsetDateTime cutoff = InvoicingWrites.toDatabase(now.minus(InvoiceVoidRequest.VALIDITY));
        return switch (InvoiceVoidStatus.valueOf(status)) {
            case PENDING -> INVOICING_INVOICE_VOID_DECISION.ID.isNull().and(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT.ge(cutoff));
            case EXPIRED -> INVOICING_INVOICE_VOID_DECISION.ID.isNull().and(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT.lt(cutoff));
            case APPROVED -> INVOICING_INVOICE_VOID_DECISION.DECISION.eq(InvoiceVoidOutcome.APPROVED.code());
            case REJECTED -> INVOICING_INVOICE_VOID_DECISION.DECISION.eq(InvoiceVoidOutcome.REJECTED.code());
        };
    }

    @Override
    public void insertRequest(InstitutionId institution, InvoiceVoidRequest request, String requestKey, String requestHash) {
        InvoicingWrites.translating(() -> dsl.insertInto(INVOICING_INVOICE_VOID_REQUEST)
                .set(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID, institution.value())
                .set(INVOICING_INVOICE_VOID_REQUEST.ID, request.id())
                .set(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID, request.invoiceId())
                .set(INVOICING_INVOICE_VOID_REQUEST.REASON_CODE, request.reason().code())
                .set(INVOICING_INVOICE_VOID_REQUEST.REASON_TEXT, request.reasonText())
                .set(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_BY, request.requestedBy())
                .set(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT, InvoicingWrites.toDatabase(request.requestedAt()))
                .set(INVOICING_INVOICE_VOID_REQUEST.REQUEST_KEY, requestKey)
                .set(INVOICING_INVOICE_VOID_REQUEST.REQUEST_HASH, requestHash)
                .execute());
    }

    @Override
    public void insertDecision(InstitutionId institution, InvoiceVoidDecision decision, String requestKey, String requestHash) {
        InvoicingWrites.translating(() -> dsl.insertInto(INVOICING_INVOICE_VOID_DECISION)
                .set(INVOICING_INVOICE_VOID_DECISION.INSTITUTION_ID, institution.value())
                .set(INVOICING_INVOICE_VOID_DECISION.ID, decision.id())
                .set(INVOICING_INVOICE_VOID_DECISION.REQUEST_ID, decision.requestId())
                .set(INVOICING_INVOICE_VOID_DECISION.DECISION, decision.outcome().code())
                .set(INVOICING_INVOICE_VOID_DECISION.DECIDED_BY, decision.decidedBy())
                .set(INVOICING_INVOICE_VOID_DECISION.DECIDED_AT, InvoicingWrites.toDatabase(decision.decidedAt()))
                .set(INVOICING_INVOICE_VOID_DECISION.REQUEST_KEY, requestKey)
                .set(INVOICING_INVOICE_VOID_DECISION.REQUEST_HASH, requestHash)
                .execute());
    }

    private List<InvoiceVoidFile> files(Condition where) {
        return dsl.select(columns()).from(joined()).where(where)
                .orderBy(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT.desc(), INVOICING_INVOICE_VOID_REQUEST.ID.asc())
                .fetch(JooqInvoiceVoidRepository::fileOf);
    }

    private static Table<?> joined() {
        return INVOICING_INVOICE_VOID_REQUEST
                .join(INVOICING_FISCAL_DOCUMENT).on(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID
                        .eq(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID)
                        .and(INVOICING_FISCAL_DOCUMENT.ID.eq(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID)))
                .leftJoin(INVOICING_INVOICE_VOID_DECISION).on(INVOICING_INVOICE_VOID_DECISION.INSTITUTION_ID
                        .eq(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID)
                        .and(INVOICING_INVOICE_VOID_DECISION.REQUEST_ID.eq(INVOICING_INVOICE_VOID_REQUEST.ID)));
    }

    private static List<Field<?>> columns() {
        List<Field<?>> columns = new ArrayList<>();
        columns.add(INVOICING_INVOICE_VOID_REQUEST.ID);
        columns.add(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID);
        columns.add(INVOICING_INVOICE_VOID_REQUEST.REASON_CODE);
        columns.add(INVOICING_INVOICE_VOID_REQUEST.REASON_TEXT);
        columns.add(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_BY);
        columns.add(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT);
        columns.add(INVOICING_INVOICE_VOID_REQUEST.REQUEST_HASH);
        columns.add(INVOICING_INVOICE_VOID_DECISION.ID);
        columns.add(INVOICING_INVOICE_VOID_DECISION.DECISION);
        columns.add(INVOICING_INVOICE_VOID_DECISION.DECIDED_BY);
        columns.add(INVOICING_INVOICE_VOID_DECISION.DECIDED_AT);
        columns.add(INVOICING_INVOICE_VOID_DECISION.REQUEST_HASH);
        columns.add(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE);
        columns.add(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE);
        columns.add(INVOICING_FISCAL_DOCUMENT.TYPE_CODE);
        columns.add(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER);
        columns.add(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID);
        columns.add(INVOICING_FISCAL_DOCUMENT.ISSUED_BY);
        return columns;
    }

    private static InvoiceVoidFile fileOf(Record row) {
        InvoiceVoidDecision decision = row.get(INVOICING_INVOICE_VOID_DECISION.ID) == null ? null
                : new InvoiceVoidDecision(row.get(INVOICING_INVOICE_VOID_DECISION.ID), row.get(INVOICING_INVOICE_VOID_REQUEST.ID),
                        InvoiceVoidOutcome.parse(row.get(INVOICING_INVOICE_VOID_DECISION.DECISION)),
                        row.get(INVOICING_INVOICE_VOID_DECISION.DECIDED_BY),
                        InvoicingWrites.fromDatabase(row.get(INVOICING_INVOICE_VOID_DECISION.DECIDED_AT)));
        InvoiceVoidRequest request = InvoiceVoidRequest.rehydrate(row.get(INVOICING_INVOICE_VOID_REQUEST.ID),
                row.get(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID),
                InvoiceVoidReason.parse(row.get(INVOICING_INVOICE_VOID_REQUEST.REASON_CODE)),
                row.get(INVOICING_INVOICE_VOID_REQUEST.REASON_TEXT), row.get(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_BY),
                InvoicingWrites.fromDatabase(row.get(INVOICING_INVOICE_VOID_REQUEST.REQUESTED_AT)), decision);
        return new InvoiceVoidFile(request,
                numberOf(row.get(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE), row.get(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE),
                        row.get(INVOICING_FISCAL_DOCUMENT.TYPE_CODE), row.get(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER)),
                row.get(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID), row.get(INVOICING_FISCAL_DOCUMENT.ISSUED_BY),
                row.get(INVOICING_INVOICE_VOID_REQUEST.REQUEST_HASH),
                decision == null ? null : row.get(INVOICING_INVOICE_VOID_DECISION.REQUEST_HASH));
    }

    private static String numberOf(String establishment, String point, String type, long sequence) {
        return new FiscalDocumentNumber(establishment, point, type, sequence).format();
    }

    private static FiscalDocumentStatus statusOf(String code) {
        for (FiscalDocumentStatus status : FiscalDocumentStatus.values()) {
            if (status.code().equals(code)) {
                return status;
            }
        }
        throw new IllegalStateException("a stored fiscal document has a status the domain does not know");
    }
}
