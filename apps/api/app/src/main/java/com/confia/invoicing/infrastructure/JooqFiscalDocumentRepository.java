package com.confia.invoicing.infrastructure;

import static confia.generated.jooq.tables.InvoicingFiscalDocument.INVOICING_FISCAL_DOCUMENT;
import static confia.generated.jooq.tables.InvoicingFiscalDocumentLine.INVOICING_FISCAL_DOCUMENT_LINE;

import com.confia.invoicing.application.FiscalDocumentRepository;
import com.confia.invoicing.application.InvoiceFilter;
import com.confia.invoicing.application.InvoiceSummary;
import com.confia.invoicing.application.InvoiceView;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.PageRequest;
import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.FiscalDocumentLine;
import com.confia.invoicing.domain.FiscalDocumentNumber;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Percentage;
import com.confia.shared.infrastructure.money.MoneyColumns;
import confia.generated.jooq.tables.records.InvoicingFiscalDocumentLineRecord;
import confia.generated.jooq.tables.records.InvoicingFiscalDocumentRecord;
import java.util.ArrayList;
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
                .and(INVOICING_FISCAL_DOCUMENT.ID.eq(id)), institution).map(StoredInvoice::invoice);
    }

    @Override
    public Optional<InvoiceView> findByPayment(InstitutionId institution, UUID paymentId) {
        return find(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID.eq(paymentId))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code())), institution)
                .map(StoredInvoice::invoice);
    }

    @Override
    public Optional<StoredInvoice> findByRequestKey(InstitutionId institution, String requestKey) {
        return find(INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value())
                .and(INVOICING_FISCAL_DOCUMENT.REQUEST_KEY.eq(requestKey)), institution);
    }

    @Override
    public Page<InvoiceSummary> list(InstitutionId institution, PageRequest request, InvoiceFilter filter) {
        Condition scope = INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institution.value());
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
        List<Field<?>> columns = new ArrayList<>();
        for (Field<?> field : INVOICING_FISCAL_DOCUMENT.fields()) {
            if (!INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED.equals(field)) {
                columns.add(field);
            }
        }
        columns.add(INVOICING_FISCAL_DOCUMENT.RECEIVER_RTN_ENCRYPTED.isNotNull().as("has_rtn"));
        return dsl.select(columns).from(INVOICING_FISCAL_DOCUMENT).where(where).fetchOptional().map(row -> {
                    InvoicingFiscalDocumentRecord document = row.into(INVOICING_FISCAL_DOCUMENT);
                    List<InvoiceView.Line> lines = dsl.selectFrom(INVOICING_FISCAL_DOCUMENT_LINE)
                            .where(INVOICING_FISCAL_DOCUMENT_LINE.INSTITUTION_ID.eq(institution.value()))
                            .and(INVOICING_FISCAL_DOCUMENT_LINE.DOCUMENT_ID.eq(document.getId()))
                            .orderBy(INVOICING_FISCAL_DOCUMENT_LINE.LINE_NUMBER.asc())
                            .fetch(JooqFiscalDocumentRepository::lineOf);
                    return new StoredInvoice(viewOf(document, row.get("has_rtn", Boolean.class), lines),
                            document.getRequestHash());
                });
    }

    private static InvoiceView.Line lineOf(InvoicingFiscalDocumentLineRecord row) {
        return new InvoiceView.Line(row.getLineNumber(), row.getChargeId(), row.getDescription(), row.getQuantity(),
                MoneyColumns.toMoney(row.getUnitPrice(), row.getCurrency()),
                MoneyColumns.toMoney(row.getDiscountAmount(), row.getCurrency()),
                row.getTaxRatePercent() == null ? null : Percentage.of(row.getTaxRatePercent()),
                MoneyColumns.toMoney(row.getTaxAmount(), row.getCurrency()),
                MoneyColumns.toMoney(row.getLineTotal(), row.getCurrency()));
    }

    private static InvoiceView viewOf(InvoicingFiscalDocumentRecord row, boolean hasRtn, List<InvoiceView.Line> lines) {
        String currency = row.getCurrency();
        FiscalDocumentNumber number = new FiscalDocumentNumber(row.getEstablishmentCode(), row.getEmissionPointCode(),
                row.getTypeCode(), row.getSequenceNumber());
        return new InvoiceView(row.getId(), row.getDocumentType(), row.getStatus(), row.getCaiRangeId(), number.format(),
                number.establishmentCode(), number.emissionPointCode(), number.typeCode(), number.sequenceNumber(),
                row.getCai(), row.getAuthorizedFrom(), row.getAuthorizedTo(), row.getIssuanceDeadline(),
                InvoicingWrites.fromDatabase(row.getIssuedAt()),
                new InvoiceView.Issuer(row.getIssuerName(), row.getIssuerRtn(), row.getIssuerAddress()),
                row.getReceiverName(), hasRtn, MoneyColumns.toMoney(row.getSubtotal(), currency),
                MoneyColumns.toMoney(row.getDiscountTotal(), currency), MoneyColumns.toMoney(row.getTaxTotal(), currency),
                MoneyColumns.toMoney(row.getGrandTotal(), currency), row.getPaymentId(), row.getContentHash(),
                row.getIssuedBy(), lines);
    }
}
