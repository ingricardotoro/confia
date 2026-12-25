package com.confia.invoicing.infrastructure;

import static confia.generated.jooq.tables.InvoicingCaiRange.INVOICING_CAI_RANGE;
import static confia.generated.jooq.tables.InvoicingFiscalDocument.INVOICING_FISCAL_DOCUMENT;
import static confia.generated.jooq.tables.InvoicingInvoiceVoidDecision.INVOICING_INVOICE_VOID_DECISION;
import static confia.generated.jooq.tables.InvoicingInvoiceVoidRequest.INVOICING_INVOICE_VOID_REQUEST;

import com.confia.invoicing.application.CaiRangeFilter;
import com.confia.invoicing.application.ContinuityFilter;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.PageRequest;
import com.confia.invoicing.application.SequenceContinuityRepository;
import com.confia.invoicing.application.VoidedNumber;
import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.DocumentCounts;
import com.confia.invoicing.domain.FiscalDocumentNumber;
import com.confia.invoicing.domain.FiscalDocumentStatus;
import com.confia.invoicing.domain.InvoiceVoidOutcome;
import com.confia.invoicing.domain.NumberInterval;
import com.confia.invoicing.domain.RangeContinuity;
import com.confia.kernel.InstitutionId;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * The jOOQ adapter of {@link SequenceContinuityRepository} over {@code invoicing_cai_range}, {@code invoicing_fiscal_document} and the
 * records of a void. It only reads: there is no statement that inserts, updates or deletes. Every value is a bound parameter.
 *
 * <p>The figures of the ranges of a page are counted from their documents in one grouped statement that also reads the counter of
 * each range. The ranges, their counts and the detail are read by separate statements, so the use case runs them in one read-only
 * snapshot ({@code TransactionRunner#executeReadOnlySnapshot}): a document being issued (its row and the advance of the counter
 * commit together) is then in all the figures or in none.
 * The numbers without a document are found from the documents of the range with a window function, never by generating the numbers
 * of the gap, so the cost depends on the documents and not on how far the counter jumped.
 */
public final class JooqSequenceContinuityRepository implements SequenceContinuityRepository {

    private static final Map<String, List<Field<?>>> SORTABLE = Map.of(
            "establishmentCode", List.of(INVOICING_CAI_RANGE.ESTABLISHMENT_CODE, INVOICING_CAI_RANGE.EMISSION_POINT_CODE,
                    INVOICING_CAI_RANGE.DOCUMENT_TYPE, INVOICING_CAI_RANGE.RANGE_FROM),
            "rangeFrom", List.of(INVOICING_CAI_RANGE.RANGE_FROM),
            "authorizedOn", List.of(INVOICING_CAI_RANGE.AUTHORIZED_ON),
            "issuanceDeadline", List.of(INVOICING_CAI_RANGE.ISSUANCE_DEADLINE));

    private final DSLContext dsl;

    public JooqSequenceContinuityRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Page<RangeContinuity> list(InstitutionId institutionId, PageRequest request, ContinuityFilter filter) {
        Condition scope = INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value());
        if (filter.documentType() != null) {
            scope = scope.and(INVOICING_CAI_RANGE.DOCUMENT_TYPE.eq(filter.documentType().code()));
        }
        if (filter.status() != null) {
            scope = scope.and(JooqCaiRangeRepository.displayed(new CaiRangeFilter(filter.status(), filter.today())));
        }
        long total = dsl.fetchCount(INVOICING_CAI_RANGE, scope);
        List<CaiRange> ranges = dsl.selectFrom(INVOICING_CAI_RANGE).where(scope)
                .orderBy(order(request))
                .limit(request.size()).offset(request.offset())
                .fetch(JooqCaiRangeRepository::toDomain);
        Map<UUID, DocumentCounts> counts = countsOf(institutionId, ranges.stream().map(CaiRange::id).toList());
        List<RangeContinuity> rows = ranges.stream()
                .map(range -> RangeContinuity.of(range, filter.today(), counts.getOrDefault(range.id(), NO_DOCUMENTS)))
                .toList();
        return new Page<>(rows, total, request.page(), request.size());
    }

    private static final DocumentCounts NO_DOCUMENTS = new DocumentCounts(0, 0, 0, 0, 0);

    @Override
    public Optional<RangeContinuity> find(InstitutionId institutionId, UUID rangeId, LocalDate today) {
        return dsl.selectFrom(INVOICING_CAI_RANGE)
                .where(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_CAI_RANGE.ID.eq(rangeId))
                .fetchOptional(JooqCaiRangeRepository::toDomain)
                .map(range -> RangeContinuity.of(range, today,
                        countsOf(institutionId, List.of(range.id())).getOrDefault(range.id(), NO_DOCUMENTS)));
    }

    /**
     * The counts of the documents of these ranges, read together with the counter of each. A voided document is justified when an
     * APPROVED decision of a request about it exists.
     */
    private Map<UUID, DocumentCounts> countsOf(InstitutionId institutionId, List<UUID> rangeIds) {
        Map<UUID, DocumentCounts> counts = new HashMap<>();
        if (rangeIds.isEmpty()) {
            return counts;
        }
        Condition voided = INVOICING_FISCAL_DOCUMENT.STATUS.eq(FiscalDocumentStatus.VOIDED.code());
        Condition inForce = INVOICING_FISCAL_DOCUMENT.STATUS.in(FiscalDocumentStatus.ISSUED.code(),
                FiscalDocumentStatus.CREDITED.code());
        Condition approved = DSL.exists(DSL.selectOne().from(INVOICING_INVOICE_VOID_REQUEST)
                .join(INVOICING_INVOICE_VOID_DECISION).on(INVOICING_INVOICE_VOID_DECISION.INSTITUTION_ID
                        .eq(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID)
                        .and(INVOICING_INVOICE_VOID_DECISION.REQUEST_ID.eq(INVOICING_INVOICE_VOID_REQUEST.ID)))
                .where(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID))
                .and(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID.eq(INVOICING_FISCAL_DOCUMENT.ID))
                .and(INVOICING_INVOICE_VOID_DECISION.DECISION.eq(InvoiceVoidOutcome.APPROVED.code())));
        Condition insideCounter = INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER
                .between(INVOICING_CAI_RANGE.RANGE_FROM, INVOICING_CAI_RANGE.CURRENT_NUMBER);
        dsl.select(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID, DSL.count(), DSL.count().filterWhere(inForce),
                        DSL.count().filterWhere(voided), DSL.count().filterWhere(voided.and(approved)),
                        DSL.count().filterWhere(insideCounter))
                .from(INVOICING_FISCAL_DOCUMENT)
                .join(INVOICING_CAI_RANGE).on(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID)
                        .and(INVOICING_CAI_RANGE.ID.eq(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID)))
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID.in(rangeIds))
                .groupBy(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID)
                .forEach(row -> counts.put(row.value1(),
                        new DocumentCounts(row.value2(), row.value3(), row.value4(), row.value5(), row.value6())));
        return counts;
    }

    @Override
    public List<NumberInterval> missingIntervals(InstitutionId institutionId, RangeContinuity range, int limit) {
        // The numbers that have a document up to the counter, and one sentinel after the counter that closes the last run. The
        // previous number of each one (the number before the range for the first) tells where a run without document starts.
        Table<?> withDocuments = dsl.select(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER.as("n"))
                .from(INVOICING_FISCAL_DOCUMENT)
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID.eq(range.rangeId()))
                .and(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER.between(range.rangeFrom(), range.currentNumber()))
                .unionAll(dsl.select(DSL.val(range.currentNumber() + 1).as("n")))
                .asTable("numbers");
        Field<Long> numberOfRow = withDocuments.field("n", Long.class);
        Field<Long> previous = DSL.lag(numberOfRow, 1, DSL.val(range.rangeFrom() - 1)).over().orderBy(numberOfRow);
        Table<?> pairs = dsl.select(numberOfRow.as("n"), previous.as("previous")).from(withDocuments).asTable("pairs");
        Field<Long> pairNumber = pairs.field("n", Long.class);
        Field<Long> pairPrevious = pairs.field("previous", Long.class);
        return dsl.select(pairPrevious.add(1L), pairNumber.sub(1L)).from(pairs)
                .where(pairNumber.sub(pairPrevious).gt(1L))
                .orderBy(pairNumber.asc())
                .limit(limit)
                .fetch(row -> new NumberInterval(row.value1(), row.value2()));
    }

    @Override
    public Page<VoidedNumber> voidedNumbers(InstitutionId institutionId, UUID rangeId, PageRequest request) {
        Table<?> approved = INVOICING_INVOICE_VOID_REQUEST.join(INVOICING_INVOICE_VOID_DECISION)
                .on(INVOICING_INVOICE_VOID_DECISION.INSTITUTION_ID.eq(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID)
                        .and(INVOICING_INVOICE_VOID_DECISION.REQUEST_ID.eq(INVOICING_INVOICE_VOID_REQUEST.ID))
                        .and(INVOICING_INVOICE_VOID_DECISION.DECISION.eq(InvoiceVoidOutcome.APPROVED.code())));
        Table<?> joined = INVOICING_FISCAL_DOCUMENT.leftJoin(approved)
                .on(INVOICING_INVOICE_VOID_REQUEST.INSTITUTION_ID.eq(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID)
                        .and(INVOICING_INVOICE_VOID_REQUEST.DOCUMENT_ID.eq(INVOICING_FISCAL_DOCUMENT.ID)));
        Condition scope = INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institutionId.value())
                .and(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID.eq(rangeId))
                .and(INVOICING_FISCAL_DOCUMENT.STATUS.eq(FiscalDocumentStatus.VOIDED.code()));
        long total = dsl.fetchCount(dsl.selectOne().from(joined).where(scope));
        SortField<?> order = request.ascending() ? INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER.asc()
                : INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER.desc();
        List<VoidedNumber> rows = dsl.select(INVOICING_FISCAL_DOCUMENT.ID, INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER,
                        INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE, INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE,
                        INVOICING_FISCAL_DOCUMENT.TYPE_CODE, INVOICING_FISCAL_DOCUMENT.ISSUED_AT,
                        INVOICING_INVOICE_VOID_DECISION.ID, INVOICING_INVOICE_VOID_DECISION.DECIDED_AT,
                        INVOICING_INVOICE_VOID_DECISION.DECIDED_BY, INVOICING_INVOICE_VOID_REQUEST.REASON_CODE)
                .from(joined).where(scope)
                .orderBy(order)
                .limit(request.size()).offset(request.offset())
                .fetch(JooqSequenceContinuityRepository::voidedOf);
        return new Page<>(rows, total, request.page(), request.size());
    }

    private static VoidedNumber voidedOf(Record row) {
        VoidedNumber.Decision decision = row.get(INVOICING_INVOICE_VOID_DECISION.ID) == null ? null
                : new VoidedNumber.Decision(InvoicingWrites.fromDatabase(row.get(INVOICING_INVOICE_VOID_DECISION.DECIDED_AT)),
                        row.get(INVOICING_INVOICE_VOID_DECISION.DECIDED_BY), row.get(INVOICING_INVOICE_VOID_REQUEST.REASON_CODE));
        long sequence = row.get(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER);
        return new VoidedNumber(row.get(INVOICING_FISCAL_DOCUMENT.ID), sequence,
                new FiscalDocumentNumber(row.get(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE),
                        row.get(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE), row.get(INVOICING_FISCAL_DOCUMENT.TYPE_CODE),
                        sequence).format(),
                InvoicingWrites.fromDatabase(row.get(INVOICING_FISCAL_DOCUMENT.ISSUED_AT)), decision);
    }

    private static List<SortField<?>> order(PageRequest request) {
        List<SortField<?>> fields = new java.util.ArrayList<>();
        for (Field<?> field : SORTABLE.get(request.sortField())) {
            fields.add(request.ascending() ? field.asc() : field.desc());
        }
        fields.add(INVOICING_CAI_RANGE.ID.asc());
        return fields;
    }
}
