package com.confia.invoicing.infrastructure;

import static confia.generated.jooq.tables.InvoicingFiscalDocument.INVOICING_FISCAL_DOCUMENT;
import static confia.generated.jooq.tables.InvoicingFiscalDocumentLine.INVOICING_FISCAL_DOCUMENT_LINE;

import com.confia.invoicing.application.CreditNoteSummary;
import com.confia.invoicing.application.CreditNoteView;
import com.confia.invoicing.application.FiscalDocumentRepository;
import com.confia.invoicing.application.InvoiceFilter;
import com.confia.invoicing.application.InvoiceSummary;
import com.confia.invoicing.application.InvoiceView;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.PageRequest;
import com.confia.invoicing.domain.CreditNote;
import com.confia.invoicing.domain.CreditNoteLine;
import com.confia.invoicing.domain.CreditableInvoice;
import com.confia.invoicing.domain.CreditableLine;
import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.FiscalDocumentLine;
import com.confia.invoicing.domain.FiscalDocumentNumber;
import com.confia.invoicing.domain.FiscalDocumentStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.InvoiceVoidRequestDecidedException;
import com.confia.invoicing.domain.PreviouslyCredited;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import com.confia.shared.infrastructure.money.MoneyColumns;
import confia.generated.jooq.tables.records.InvoicingFiscalDocumentLineRecord;
import confia.generated.jooq.tables.records.InvoicingFiscalDocumentRecord;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.DSL;

/**
 * The jOOQ adapter of {@link FiscalDocumentRepository} over {@code invoicing_fiscal_document} and its lines. It only inserts and
 * reads: there is no statement that updates or deletes (the database refuses both as well, INV-25). Every amount goes in and out
 * through {@link MoneyColumns}, never built by hand, and the encrypted RTN of the receiver is never selected: a read says only
 * whether the document carries one.
 */
public final class JooqFiscalDocumentRepository implements FiscalDocumentRepository {

    private final DSLContext dsl;

    public JooqFiscalDocumentRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void insert(InstitutionId institution, FiscalDocument document, String contentHash, String receiverRtnEncrypted,
            String requestKey, String requestHash) {
        InvoicingWrites.translating(() -> {
            dsl.insertInto(INVOICING_FISCAL_DOCUMENT)
                    .set(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID, institution.value())
                    .set(INVOICING_FISCAL_DOCUMENT.ID, document.id())
                    .set(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE, document.documentType().code())
                    .set(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID, document.caiRangeId())
                    .set(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE, document.number().establishmentCode())
                    .set(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE, document.number().emissionPointCode())
                    .set(INVOICING_FISCAL_DOCUMENT.TYPE_CODE, document.number().typeCode())
                    .set(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER, document.number().sequenceNumber())
                    .set(INVOICING_FISCAL_DOCUMENT.CAI, document.cai())
                    .set(INVOICING_FISCAL_DOCUMENT.AUTHORIZED_FROM, document.authorizedFrom())
                    .set(INVOICING_FISCAL_DOCUMENT.AUTHORIZED_TO, document.authorizedTo())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUANCE_DEADLINE, document.issuanceDeadline())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUED_AT, InvoicingWrites.toDatabase(document.issuedAt()))
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUER_NAME, document.issuer().name())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUER_RTN, document.issuer().rtn())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUER_ADDRESS, document.issuer().address())
                    .set(INVOICING_FISCAL_DOCUMENT.RECEIVER_NAME, document.receiver().name())
                    .set(INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED, receiverRtnEncrypted)
                    .set(INVOICING_FISCAL_DOCUMENT.SUBTOTAL, MoneyColumns.amountColumn(document.subtotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.DISCOUNT_TOTAL, MoneyColumns.amountColumn(document.discountTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.TAX_TOTAL, MoneyColumns.amountColumn(document.taxTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.GRAND_TOTAL, MoneyColumns.amountColumn(document.grandTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.CURRENCY, MoneyColumns.currencyColumn(document.grandTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.STATUS, document.status().code())
                    .set(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID, document.paymentId())
                    .set(INVOICING_FISCAL_DOCUMENT.CONTENT_HASH, contentHash)
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUED_BY, document.issuedBy())
                    .set(INVOICING_FISCAL_DOCUMENT.REQUEST_KEY, requestKey)
                    .set(INVOICING_FISCAL_DOCUMENT.REQUEST_HASH, requestHash)
                    .execute();
            for (FiscalDocumentLine line : document.lines()) {
                dsl.insertInto(INVOICING_FISCAL_DOCUMENT_LINE)
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID, institution.value())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.ID, UUID.randomUUID())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID, document.id())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER, line.lineNumber())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.CHARGE_ID, line.chargeId())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.DESCRIPTION, line.description())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.QUANTITY, line.quantity())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.UNIT_PRICE, MoneyColumns.amountColumn(line.unitPrice()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.DISCOUNT_AMOUNT, MoneyColumns.amountColumn(line.discountAmount()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.TAX_RATE_PERCENT,
                                line.taxRatePercent() == null ? null : line.taxRatePercent().value())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.TAX_AMOUNT, MoneyColumns.amountColumn(line.taxAmount()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.LINE_TOTAL, MoneyColumns.amountColumn(line.lineTotal()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY, MoneyColumns.currencyColumn(line.lineTotal()))
                        .execute();
            }
        });
    }

    @Override
    public Optional<InvoiceView> findById(InstitutionId institution, UUID id) {
        return find(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(id))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code())), institution).map(StoredInvoice::invoice);
    }

    @Override
    public Optional<InvoiceView> findByPayment(InstitutionId institution, UUID paymentId) {
        return find(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID.eq(paymentId))
                // A voided invoice freed its payment: the payment can hold a voided invoice and a new one, and only the one that is not
                // voided answers here (the one-invoice-per-payment index leaves the voided ones out, V56).
                .and(INVOICING_FISCAL_DOCUMENT.STATUS.ne(FiscalDocumentStatus.VOIDED.code()))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code())), institution)
                .map(StoredInvoice::invoice);
    }

    @Override
    public Optional<StoredInvoice> findByRequestKey(InstitutionId institution, String requestKey) {
        return find(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.REQUEST_KEY.eq(requestKey))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code())), institution);
    }

    @Override
    public Page<InvoiceSummary> list(InstitutionId institution, PageRequest request, InvoiceFilter filter) {
        Condition scope = INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code()));
        if (filter.paymentId() != null) {
            scope = scope.and(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID.eq(filter.paymentId()));
        }
        if (filter.readablePayments() != null) {
            scope = filter.readablePayments().isEmpty() ? scope.and(DSL.falseCondition())
                    : scope.and(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID.in(filter.readablePayments()));
        }
        long total = dsl.fetchCount(INVOICING_FISCAL_DOCUMENT, scope);
        SortField<?> order = request.ascending() ? INVOICING_FISCAL_DOCUMENT.ISSUED_AT.asc()
                : INVOICING_FISCAL_DOCUMENT.ISSUED_AT.desc();
        List<InvoiceSummary> rows = dsl.select(INVOICING_FISCAL_DOCUMENT.ID, INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE,
                INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE, INVOICING_FISCAL_DOCUMENT.TYPE_CODE,
                INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER, INVOICING_FISCAL_DOCUMENT.STATUS,
                INVOICING_FISCAL_DOCUMENT.ISSUED_AT, INVOICING_FISCAL_DOCUMENT.RECEIVER_NAME,
                INVOICING_FISCAL_DOCUMENT.GRAND_TOTAL, INVOICING_FISCAL_DOCUMENT.CURRENCY,
                INVOICING_FISCAL_DOCUMENT.PAYMENT_ID)
                .from(INVOICING_FISCAL_DOCUMENT).where(scope)
                .orderBy(order, INVOICING_FISCAL_DOCUMENT.ID.asc())
                .limit(request.size()).offset(request.offset())
                .fetch(row -> new InvoiceSummary(row.get(INVOICING_FISCAL_DOCUMENT.ID),
                        new FiscalDocumentNumber(row.get(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE),
                                row.get(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE),
                                row.get(INVOICING_FISCAL_DOCUMENT.TYPE_CODE),
                                row.get(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER)).format(),
                        row.get(INVOICING_FISCAL_DOCUMENT.STATUS),
                        InvoicingWrites.fromDatabase(row.get(INVOICING_FISCAL_DOCUMENT.ISSUED_AT)),
                        row.get(INVOICING_FISCAL_DOCUMENT.RECEIVER_NAME),
                        MoneyColumns.toMoney(row.get(INVOICING_FISCAL_DOCUMENT.GRAND_TOTAL),
                                row.get(INVOICING_FISCAL_DOCUMENT.CURRENCY)),
                        row.get(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID)));
        return new Page<>(rows, total, request.page(), request.size());
    }

    /** The document and its lines; the encrypted RTN is not read, only whether it exists. */
    private Optional<StoredInvoice> find(Condition where, InstitutionId institution) {
        return dsl.select(readableColumns()).from(INVOICING_FISCAL_DOCUMENT).where(where).fetchOptional().map(row -> {
            InvoicingFiscalDocumentRecord document = row.into(INVOICING_FISCAL_DOCUMENT);
            List<InvoicingFiscalDocumentLineRecord> lines = dsl.selectFrom(INVOICING_FISCAL_DOCUMENT_LINE)
                    .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                    .and(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID.eq(document.getId()))
                    .orderBy(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER.asc()).fetch();
            Map<UUID, BigDecimal> credited = creditedTotals(institution, lines);
            List<InvoiceView.Line> views = lines.stream().map(line -> lineOf(line, credited.get(line.getId()))).toList();
            return new StoredInvoice(viewOf(document, row.get("has_rtn", Boolean.class), views,
                    creditNotesOf(institution, document.getId())), document.getRequestHash());
        });
    }

    /** Every column of the document but the encrypted RTN, which is replaced by whether it exists. */
    private static List<Field<?>> readableColumns() {
        List<Field<?>> columns = new ArrayList<>();
        for (Field<?> field : INVOICING_FISCAL_DOCUMENT.fields()) {
            if (!INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED.equals(field)) {
                columns.add(field);
            }
        }
        columns.add(INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED.isNotNull().as("has_rtn"));
        return columns;
    }

    /** What the credit notes credited of each of these lines of an invoice, by line; a line no note touched is absent. */
    private Map<UUID, BigDecimal> creditedTotals(InstitutionId institution, List<InvoicingFiscalDocumentLineRecord> lines) {
        Map<UUID, BigDecimal> totals = new HashMap<>();
        if (lines.isEmpty()) {
            return totals;
        }
        Field<BigDecimal> sum = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.LINE_TOTAL);
        dsl.select(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID, sum).from(INVOICING_FISCAL_DOCUMENT_LINE)
                .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID.in(lines.stream()
                        .map(InvoicingFiscalDocumentLineRecord::getId).toList()))
                .groupBy(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID)
                .fetch().forEach(row -> totals.put(row.get(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID), row.get(sum)));
        return totals;
    }

    private static InvoiceView.Line lineOf(InvoicingFiscalDocumentLineRecord row, BigDecimal creditedTotal) {
        Money total = MoneyColumns.toMoney(row.getLineTotal(), row.getCurrency());
        Money credited = creditedTotal == null ? Money.zero(total.currency())
                : MoneyColumns.toMoney(creditedTotal, row.getCurrency());
        return new InvoiceView.Line(row.getLineNumber(), row.getChargeId(), row.getDescription(), row.getQuantity(),
                MoneyColumns.toMoney(row.getUnitPrice(), row.getCurrency()),
                MoneyColumns.toMoney(row.getDiscountAmount(), row.getCurrency()),
                row.getTaxRatePercent() == null ? null : Percentage.of(row.getTaxRatePercent()),
                MoneyColumns.toMoney(row.getTaxAmount(), row.getCurrency()), total, total.subtract(credited));
    }

    private static InvoiceView viewOf(InvoicingFiscalDocumentRecord row, boolean hasRtn, List<InvoiceView.Line> lines,
            List<CreditNoteSummary> creditNotes) {
        String currency = row.getCurrency();
        FiscalDocumentNumber number = numberOf(row);
        return new InvoiceView(row.getId(), row.getDocumentType(), row.getStatus(), row.getCaiRangeId(), number.format(),
                number.establishmentCode(), number.emissionPointCode(), number.typeCode(), number.sequenceNumber(),
                row.getCai(), row.getAuthorizedFrom(), row.getAuthorizedTo(), row.getIssuanceDeadline(),
                InvoicingWrites.fromDatabase(row.getIssuedAt()),
                new InvoiceView.Issuer(row.getIssuerName(), row.getIssuerRtn(), row.getIssuerAddress()),
                row.getReceiverName(), hasRtn, MoneyColumns.toMoney(row.getSubtotal(), currency),
                MoneyColumns.toMoney(row.getDiscountTotal(), currency), MoneyColumns.toMoney(row.getTaxTotal(), currency),
                MoneyColumns.toMoney(row.getGrandTotal(), currency), row.getPaymentId(), row.getContentHash(),
                row.getIssuedBy(), lines, creditNotes, null);
    }

    private static FiscalDocumentNumber numberOf(InvoicingFiscalDocumentRecord row) {
        return new FiscalDocumentNumber(row.getEstablishmentCode(), row.getEmissionPointCode(), row.getTypeCode(),
                row.getSequenceNumber());
    }

    // --- credit notes (docs/cortes/invoicing-credit-notes.md) ---

    @Override
    public Optional<CreditableInvoice> lockCreditable(InstitutionId institution, UUID invoiceId) {
        // The row of the invoice first, FOR UPDATE: two notes of one invoice take turns here, and everything read below is read after the
        // lock, so a note that committed while this waited is counted (the statements of READ COMMITTED each take a new snapshot).
        Optional<InvoicingFiscalDocumentRecord> locked = dsl.selectFrom(INVOICING_FISCAL_DOCUMENT)
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(invoiceId))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code()))
                .forUpdate().fetchOptional();
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        InvoicingFiscalDocumentRecord invoice = locked.get();
        List<InvoicingFiscalDocumentLineRecord> lines = dsl.selectFrom(INVOICING_FISCAL_DOCUMENT_LINE)
                .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID.eq(invoiceId))
                .orderBy(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER.asc()).fetch();
        Field<BigDecimal> total = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.LINE_TOTAL);
        Field<BigDecimal> tax = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.TAX_AMOUNT);
        Field<BigDecimal> discount = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.DISCOUNT_AMOUNT);
        Map<UUID, org.jooq.Record4<UUID, BigDecimal, BigDecimal, BigDecimal>> credited = new HashMap<>();
        dsl.select(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID, total, tax, discount)
                .from(INVOICING_FISCAL_DOCUMENT_LINE)
                .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID.in(lines.stream()
                        .map(InvoicingFiscalDocumentLineRecord::getId).toList()))
                .groupBy(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID)
                .fetch().forEach(row -> credited.put(row.value1(), row));
        CurrencyCode currency = CurrencyCode.valueOf(invoice.getCurrency());
        List<CreditableLine> creditable = new ArrayList<>(lines.size());
        for (InvoicingFiscalDocumentLineRecord line : lines) {
            var sums = credited.get(line.getId());
            creditable.add(new CreditableLine(line.getId(), documentLineOf(line),
                    sums == null ? Money.zero(currency) : MoneyColumns.toMoney(sums.get(total), invoice.getCurrency()),
                    sums == null ? Money.zero(currency) : MoneyColumns.toMoney(sums.get(tax), invoice.getCurrency()),
                    sums == null ? Money.zero(currency) : MoneyColumns.toMoney(sums.get(discount), invoice.getCurrency())));
        }
        return Optional.of(new CreditableInvoice(invoiceId, FiscalDocumentType.INVOICE, statusOf(invoice.getStatus()),
                invoice.getIssuedBy(), invoice.getPaymentId(), creditable));
    }

    private static FiscalDocumentStatus statusOf(String code) {
        for (FiscalDocumentStatus status : FiscalDocumentStatus.values()) {
            if (status.code().equals(code)) {
                return status;
            }
        }
        throw new IllegalStateException("a stored fiscal document has a status the domain does not know");
    }

    private static FiscalDocumentLine documentLineOf(InvoicingFiscalDocumentLineRecord row) {
        return new FiscalDocumentLine(row.getChargeId(), row.getLineNumber(), row.getDescription(), row.getQuantity(),
                MoneyColumns.toMoney(row.getUnitPrice(), row.getCurrency()),
                MoneyColumns.toMoney(row.getDiscountAmount(), row.getCurrency()),
                row.getTaxRatePercent() == null ? null : Percentage.of(row.getTaxRatePercent()),
                MoneyColumns.toMoney(row.getTaxAmount(), row.getCurrency()),
                MoneyColumns.toMoney(row.getLineTotal(), row.getCurrency()));
    }

    @Override
    public Optional<InvoiceBasis> basisOf(InstitutionId institution, UUID invoiceId) {
        return dsl.select(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE, INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE,
                INVOICING_FISCAL_DOCUMENT.TYPE_CODE, INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER,
                INVOICING_FISCAL_DOCUMENT.RECEIVER_NAME, INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED)
                .from(INVOICING_FISCAL_DOCUMENT)
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(invoiceId))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code()))
                .fetchOptional().map(row -> {
                    Map<UUID, Integer> numbers = new LinkedHashMap<>();
                    dsl.select(INVOICING_FISCAL_DOCUMENT_LINE.ID, INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER)
                            .from(INVOICING_FISCAL_DOCUMENT_LINE)
                            .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                            .and(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID.eq(invoiceId))
                            .orderBy(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER.asc())
                            .fetch().forEach(line -> numbers.put(line.value1(), line.value2()));
                    return new InvoiceBasis(invoiceId,
                            new FiscalDocumentNumber(row.get(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE),
                                    row.get(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE),
                                    row.get(INVOICING_FISCAL_DOCUMENT.TYPE_CODE),
                                    row.get(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER)).format(),
                            row.get(INVOICING_FISCAL_DOCUMENT.RECEIVER_NAME),
                            row.get(INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED), numbers);
                });
    }

    @Override
    public Map<UUID, PreviouslyCredited> creditedOfCharges(InstitutionId institution, Collection<UUID> chargeIds) {
        Map<UUID, PreviouslyCredited> credited = new HashMap<>();
        if (chargeIds.isEmpty()) {
            return credited;
        }
        Field<BigDecimal> base = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.UNIT_PRICE
                .mul(INVOICING_FISCAL_DOCUMENT_LINE.QUANTITY));
        Field<BigDecimal> discount = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.DISCOUNT_AMOUNT);
        Field<BigDecimal> tax = DSL.sum(INVOICING_FISCAL_DOCUMENT_LINE.TAX_AMOUNT);
        dsl.select(INVOICING_FISCAL_DOCUMENT_LINE.CHARGE_ID, INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY, base, discount, tax)
                .from(INVOICING_FISCAL_DOCUMENT_LINE)
                .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID.isNotNull())
                .and(INVOICING_FISCAL_DOCUMENT_LINE.CHARGE_ID.in(chargeIds))
                .groupBy(INVOICING_FISCAL_DOCUMENT_LINE.CHARGE_ID, INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY)
                .fetch().forEach(row -> credited.put(row.get(INVOICING_FISCAL_DOCUMENT_LINE.CHARGE_ID),
                        new PreviouslyCredited(
                                MoneyColumns.toMoney(row.get(base), row.get(INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY)),
                                MoneyColumns.toMoney(row.get(discount), row.get(INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY)),
                                MoneyColumns.toMoney(row.get(tax), row.get(INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY)))));
        return credited;
    }

    @Override
    public void insertCreditNote(InstitutionId institution, CreditNote note, String contentHash,
            String receiverRtnEncrypted, String requestKey, String requestHash) {
        InvoicingWrites.translating(() -> {
            dsl.insertInto(INVOICING_FISCAL_DOCUMENT)
                    .set(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID, institution.value())
                    .set(INVOICING_FISCAL_DOCUMENT.ID, note.id())
                    .set(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE, note.documentType().code())
                    .set(INVOICING_FISCAL_DOCUMENT.CAI_RANGE_ID, note.caiRangeId())
                    .set(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE, note.number().establishmentCode())
                    .set(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE, note.number().emissionPointCode())
                    .set(INVOICING_FISCAL_DOCUMENT.TYPE_CODE, note.number().typeCode())
                    .set(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER, note.number().sequenceNumber())
                    .set(INVOICING_FISCAL_DOCUMENT.CAI, note.cai())
                    .set(INVOICING_FISCAL_DOCUMENT.AUTHORIZED_FROM, note.authorizedFrom())
                    .set(INVOICING_FISCAL_DOCUMENT.AUTHORIZED_TO, note.authorizedTo())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUANCE_DEADLINE, note.issuanceDeadline())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUED_AT, InvoicingWrites.toDatabase(note.issuedAt()))
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUER_NAME, note.issuer().name())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUER_RTN, note.issuer().rtn())
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUER_ADDRESS, note.issuer().address())
                    .set(INVOICING_FISCAL_DOCUMENT.RECEIVER_NAME, note.receiver().name())
                    .set(INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED, receiverRtnEncrypted)
                    .set(INVOICING_FISCAL_DOCUMENT.SUBTOTAL, MoneyColumns.amountColumn(note.subtotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.DISCOUNT_TOTAL, MoneyColumns.amountColumn(note.discountTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.TAX_TOTAL, MoneyColumns.amountColumn(note.taxTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.GRAND_TOTAL, MoneyColumns.amountColumn(note.grandTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.CURRENCY, MoneyColumns.currencyColumn(note.grandTotal()))
                    .set(INVOICING_FISCAL_DOCUMENT.STATUS, note.status().code())
                    .set(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID, note.paymentId())
                    .set(INVOICING_FISCAL_DOCUMENT.CONTENT_HASH, contentHash)
                    .set(INVOICING_FISCAL_DOCUMENT.ISSUED_BY, note.issuedBy())
                    .set(INVOICING_FISCAL_DOCUMENT.REQUEST_KEY, requestKey)
                    .set(INVOICING_FISCAL_DOCUMENT.REQUEST_HASH, requestHash)
                    .set(INVOICING_FISCAL_DOCUMENT.ORIGINAL_DOCUMENT_ID, note.originalInvoiceId())
                    .set(INVOICING_FISCAL_DOCUMENT.CREDIT_REASON_CODE, note.reason().code())
                    .set(INVOICING_FISCAL_DOCUMENT.CREDIT_REASON_TEXT, note.reasonText())
                    .execute();
            for (CreditNoteLine credited : note.lines()) {
                FiscalDocumentLine line = credited.line();
                dsl.insertInto(INVOICING_FISCAL_DOCUMENT_LINE)
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID, institution.value())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.ID, UUID.randomUUID())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID, note.id())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER, line.lineNumber())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.CHARGE_ID, line.chargeId())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.DESCRIPTION, line.description())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.QUANTITY, line.quantity())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.UNIT_PRICE, MoneyColumns.amountColumn(line.unitPrice()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.DISCOUNT_AMOUNT, MoneyColumns.amountColumn(line.discountAmount()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.TAX_RATE_PERCENT,
                                line.taxRatePercent() == null ? null : line.taxRatePercent().value())
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.TAX_AMOUNT, MoneyColumns.amountColumn(line.taxAmount()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.LINE_TOTAL, MoneyColumns.amountColumn(line.lineTotal()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.CURRENCY, MoneyColumns.currencyColumn(line.lineTotal()))
                        .set(INVOICING_FISCAL_DOCUMENT_LINE.ORIGINAL_LINE_ID, credited.originalLineId())
                        .execute();
            }
        });
    }

    @Override
    public void markCredited(InstitutionId institution, UUID invoiceId) {
        // The one change an issued document ever gets: forward, once, and only together with a note of it (the database decides).
        dsl.update(INVOICING_FISCAL_DOCUMENT)
                .set(INVOICING_FISCAL_DOCUMENT.STATUS, FiscalDocumentStatus.CREDITED.code())
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(invoiceId))
                .and(INVOICING_FISCAL_DOCUMENT.STATUS.eq(FiscalDocumentStatus.ISSUED.code()))
                .execute();
    }

    @Override
    public void markVoided(InstitutionId institution, UUID invoiceId) {
        // The one other change an issued invoice ever gets: forward, once, and only together with the approved decision of its void
        // request written by this same transaction (the database decides). When the guard refuses it, or when no issued invoice of the
        // institution is there to move, the approval cannot stand: it answers the same as a decision the invoice no longer admits.
        int[] moved = {0};
        InvoicingWrites.translating(() -> moved[0] = dsl.update(INVOICING_FISCAL_DOCUMENT)
                .set(INVOICING_FISCAL_DOCUMENT.STATUS, FiscalDocumentStatus.VOIDED.code())
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(invoiceId))
                .and(INVOICING_FISCAL_DOCUMENT.STATUS.eq(FiscalDocumentStatus.ISSUED.code()))
                .execute(), InvoiceVoidRequestDecidedException::new);
        if (moved[0] != 1) {
            throw new InvoiceVoidRequestDecidedException();
        }
    }

    @Override
    public Optional<CreditNoteView> findCreditNote(InstitutionId institution, UUID id) {
        return findNote(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(id))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.CREDIT_NOTE.code())), institution)
                .map(StoredCreditNote::note);
    }

    @Override
    public Optional<StoredCreditNote> findCreditNoteByRequestKey(InstitutionId institution, String requestKey) {
        return findNote(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.REQUEST_KEY.eq(requestKey))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.CREDIT_NOTE.code())), institution);
    }

    private Optional<StoredCreditNote> findNote(Condition where, InstitutionId institution) {
        return dsl.select(readableColumns()).from(INVOICING_FISCAL_DOCUMENT).where(where).fetchOptional().map(row -> {
            InvoicingFiscalDocumentRecord note = row.into(INVOICING_FISCAL_DOCUMENT);
            UUID original = note.getOriginalDocumentId();
            Map<UUID, Integer> originalNumbers = new HashMap<>();
            dsl.select(INVOICING_FISCAL_DOCUMENT_LINE.ID, INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER)
                    .from(INVOICING_FISCAL_DOCUMENT_LINE)
                    .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                    .and(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID.eq(original))
                    .fetch().forEach(line -> originalNumbers.put(line.value1(), line.value2()));
            List<CreditNoteView.Line> lines = dsl.selectFrom(INVOICING_FISCAL_DOCUMENT_LINE)
                    .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                    .and(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID.eq(note.getId()))
                    .orderBy(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER.asc())
                    .fetch(line -> new CreditNoteView.Line(line.getLineNumber(),
                            originalNumbers.get(line.getOriginalLineId()), line.getChargeId(), line.getDescription(),
                            line.getQuantity(), MoneyColumns.toMoney(line.getUnitPrice(), line.getCurrency()),
                            MoneyColumns.toMoney(line.getDiscountAmount(), line.getCurrency()),
                            line.getTaxRatePercent() == null ? null : Percentage.of(line.getTaxRatePercent()),
                            MoneyColumns.toMoney(line.getTaxAmount(), line.getCurrency()),
                            MoneyColumns.toMoney(line.getLineTotal(), line.getCurrency())));
            String originalNumber = dsl.select(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE,
                    INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE, INVOICING_FISCAL_DOCUMENT.TYPE_CODE,
                    INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER).from(INVOICING_FISCAL_DOCUMENT)
                    .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                    .and(INVOICING_FISCAL_DOCUMENT.ID.eq(original))
                    .fetchOne(invoice -> new FiscalDocumentNumber(invoice.value1(), invoice.value2(), invoice.value3(),
                            invoice.value4()).format());
            String currency = note.getCurrency();
            FiscalDocumentNumber number = numberOf(note);
            CreditNoteView view = new CreditNoteView(note.getId(), note.getDocumentType(), note.getStatus(),
                    note.getCaiRangeId(), number.format(), number.establishmentCode(), number.emissionPointCode(),
                    number.typeCode(), number.sequenceNumber(), note.getCai(), note.getAuthorizedFrom(),
                    note.getAuthorizedTo(), note.getIssuanceDeadline(), InvoicingWrites.fromDatabase(note.getIssuedAt()),
                    new InvoiceView.Issuer(note.getIssuerName(), note.getIssuerRtn(), note.getIssuerAddress()),
                    note.getReceiverName(), row.get("has_rtn", Boolean.class),
                    MoneyColumns.toMoney(note.getSubtotal(), currency), MoneyColumns.toMoney(note.getDiscountTotal(), currency),
                    MoneyColumns.toMoney(note.getTaxTotal(), currency), MoneyColumns.toMoney(note.getGrandTotal(), currency),
                    note.getPaymentId(), original, originalNumber, note.getCreditReasonCode(), note.getCreditReasonText(),
                    note.getContentHash(), note.getIssuedBy(), lines);
            return new StoredCreditNote(view, note.getRequestHash());
        });
    }

    @Override
    public List<CreditNoteSummary> creditNotesOf(InstitutionId institution, UUID invoiceId) {
        return dsl.select(INVOICING_FISCAL_DOCUMENT.ID, INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE,
                INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE, INVOICING_FISCAL_DOCUMENT.TYPE_CODE,
                INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER, INVOICING_FISCAL_DOCUMENT.ISSUED_AT,
                INVOICING_FISCAL_DOCUMENT.GRAND_TOTAL, INVOICING_FISCAL_DOCUMENT.CURRENCY,
                INVOICING_FISCAL_DOCUMENT.CREDIT_REASON_CODE)
                .from(INVOICING_FISCAL_DOCUMENT)
                .where(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value()))
                .and(INVOICING_FISCAL_DOCUMENT.ORIGINAL_DOCUMENT_ID.eq(invoiceId))
                .orderBy(INVOICING_FISCAL_DOCUMENT.ISSUED_AT.asc(), INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER.asc())
                .fetch(row -> new CreditNoteSummary(row.get(INVOICING_FISCAL_DOCUMENT.ID),
                        new FiscalDocumentNumber(row.get(INVOICING_FISCAL_DOCUMENT.ESTABLISHMENT_CODE),
                                row.get(INVOICING_FISCAL_DOCUMENT.EMISSION_POINT_CODE),
                                row.get(INVOICING_FISCAL_DOCUMENT.TYPE_CODE),
                                row.get(INVOICING_FISCAL_DOCUMENT.SEQUENCE_NUMBER)).format(),
                        InvoicingWrites.fromDatabase(row.get(INVOICING_FISCAL_DOCUMENT.ISSUED_AT)),
                        MoneyColumns.toMoney(row.get(INVOICING_FISCAL_DOCUMENT.GRAND_TOTAL),
                                row.get(INVOICING_FISCAL_DOCUMENT.CURRENCY)),
                        row.get(INVOICING_FISCAL_DOCUMENT.CREDIT_REASON_CODE)));
    }
}
