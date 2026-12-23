package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The invoice of a confirmed payment (docs/02-modelo-de-dominio.md, {@code FiscalDocument}; docs/04, section 9). Once issued it
 * is never edited or deleted (INV-25): this value is built whole, with the number the range gave, the issuer and the receiver
 * as they were, its lines and its exact totals (INV-30), with a deterministic canonical content that is hashed with SHA-256 outside
 * the domain, and the database refuses to change it afterwards. A correction is a new document that references this one.
 *
 * <p>The totals are the exact sums of the lines: {@code subtotal} is the sum of {@code unitPrice x quantity}, {@code
 * discountTotal} and {@code taxTotal} the sums of the discounts and the taxes, and {@code grandTotal = subtotal -
 * discountTotal + taxTotal}, which is the sum of the line totals and so the amount the payment applied to these charges.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (risk R02): the line proration (see {@link FiscalDocumentLine}), the receiver (see
 * {@link DocumentReceiver}), the number format (see {@link FiscalDocumentNumber}) and the mandatory legends, which the
 * document does not invent.
 */
public final class FiscalDocument {

    private static final String CANONICAL_HEADER = "confia-fiscal-document/v1";

    private final UUID id;
    private final CaiRange range;
    private final FiscalDocumentNumber number;
    private final Instant issuedAt;
    private final DocumentIssuer issuer;
    private final DocumentReceiver receiver;
    private final UUID paymentId;
    private final UUID issuedBy;
    private final CurrencyCode currency;
    private final List<FiscalDocumentLine> lines;
    private final Money subtotal;
    private final Money discountTotal;
    private final Money taxTotal;
    private final Money grandTotal;
    private final String canonicalContent;

    private FiscalDocument(UUID id, CaiRange range, FiscalDocumentNumber number, Instant issuedAt, DocumentIssuer issuer,
            DocumentReceiver receiver, UUID paymentId, UUID issuedBy, List<FiscalDocumentLine> lines) {
        this.id = id;
        this.range = range;
        this.number = number;
        this.issuedAt = issuedAt;
        this.issuer = issuer;
        this.receiver = receiver;
        this.paymentId = paymentId;
        this.issuedBy = issuedBy;
        this.lines = lines;
        this.currency = lines.get(0).lineTotal().currency();
        Money subtotalSum = Money.zero(currency);
        Money discountSum = Money.zero(currency);
        Money taxSum = Money.zero(currency);
        for (FiscalDocumentLine line : lines) {
            subtotalSum = subtotalSum.add(line.unitPrice().multiply(line.quantity()));
            discountSum = discountSum.add(line.discountAmount());
            taxSum = taxSum.add(line.taxAmount());
        }
        this.subtotal = subtotalSum;
        this.discountTotal = discountSum;
        this.taxTotal = taxSum;
        this.grandTotal = subtotalSum.subtract(discountSum).add(taxSum);
        this.canonicalContent = canonicalize();
    }

    /**
     * Builds the invoice from the correlative just taken and the lines of the charges the payment applied to.
     *
     * @param allocation the number taken and the range after taking it, from {@link CaiRange#allocate}
     * @param sources one per charge, in the order they show, at least one
     * @param issuedAt kept to the microsecond, like the database keeps it
     * @throws InvalidFiscalDocumentException when the range is not one of invoices, there is no line or a charge repeats
     * @throws CurrencyMismatchException when the lines are not all in one currency
     */
    public static FiscalDocument issue(UUID id, CaiRangeAllocation allocation, DocumentIssuer issuer,
            DocumentReceiver receiver, UUID paymentId, List<InvoiceSourceLine> sources, UUID issuedBy, Instant issuedAt) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(issuedBy, "issuedBy");
        Objects.requireNonNull(issuedAt, "issuedAt");
        CaiRange range = allocation.range();
        // The number of a credit note exists now (V53), so the range of an invoice is checked here and no longer by the number.
        if (sources.isEmpty() || range.documentType() != FiscalDocumentType.INVOICE) {
            throw new InvalidFiscalDocumentException();
        }
        FiscalDocumentNumber number = FiscalDocumentNumber.of(range.documentType(), range.establishmentCode(),
                range.emissionPointCode(), allocation.number());
        CurrencyCode currency = sources.get(0).applied().currency();
        Set<UUID> charges = new HashSet<>();
        List<FiscalDocumentLine> built = new ArrayList<>(sources.size());
        for (InvoiceSourceLine source : sources) {
            if (source.applied().currency() != currency) {
                throw new CurrencyMismatchException(currency, source.applied().currency());
            }
            if (!charges.add(source.chargeId())) {
                throw new InvalidFiscalDocumentException();
            }
            built.add(FiscalDocumentLine.from(built.size() + 1, source));
        }
        return new FiscalDocument(id, range, number, issuedAt.truncatedTo(ChronoUnit.MICROS), issuer, receiver, paymentId,
                issuedBy, List.copyOf(built));
    }

    /**
     * The structured content in one fixed form, the input of the content hash (INV-25): a header, then one {@code name=value}
     * line per field in a fixed order, each value written as {@code <length>:<text>} so that no value can end its own field
     * and forge another, a missing value as {@code -}, every amount as its normalized plain string at scale four, and the
     * dates and the instant in ISO 8601. The lines of the document follow as {@code line.<n>.<name>}. It is a text form of
     * its own, not JSON. The plain RTN of the receiver is part of it (the database keeps it encrypted; the hash is checked
     * after decrypting). The domain only produces this text: the hash is computed outside it (see {@code ContentHasher}).
     */
    public String canonicalContent() {
        return canonicalContent;
    }

    private String canonicalize() {
        StringBuilder out = new StringBuilder(1024);
        out.append(CANONICAL_HEADER).append('\n');
        field(out, "documentType", range.documentType().code());
        field(out, "documentId", id.toString());
        field(out, "caiRangeId", range.id().toString());
        field(out, "number", number.format());
        field(out, "establishmentCode", number.establishmentCode());
        field(out, "emissionPointCode", number.emissionPointCode());
        field(out, "typeCode", number.typeCode());
        field(out, "sequenceNumber", Long.toString(number.sequenceNumber()));
        field(out, "cai", range.cai());
        field(out, "authorizedFrom", Long.toString(range.rangeFrom()));
        field(out, "authorizedTo", Long.toString(range.rangeTo()));
        field(out, "issuanceDeadline", range.issuanceDeadline().toString());
        field(out, "issuedAt", issuedAt.toString());
        field(out, "issuer.name", issuer.name());
        field(out, "issuer.rtn", issuer.rtn());
        field(out, "issuer.address", issuer.address());
        field(out, "receiver.name", receiver.name());
        field(out, "receiver.rtn", receiver.rtn());
        field(out, "paymentId", paymentId.toString());
        field(out, "issuedBy", issuedBy.toString());
        field(out, "currency", currency.name());
        field(out, "subtotal", subtotal.toPlainString());
        field(out, "discountTotal", discountTotal.toPlainString());
        field(out, "taxTotal", taxTotal.toPlainString());
        field(out, "grandTotal", grandTotal.toPlainString());
        field(out, "lineCount", Integer.toString(lines.size()));
        for (FiscalDocumentLine line : lines) {
            String prefix = "line." + line.lineNumber() + ".";
            field(out, prefix + "chargeId", line.chargeId().toString());
            field(out, prefix + "description", line.description());
            field(out, prefix + "quantity", Integer.toString(line.quantity()));
            field(out, prefix + "unitPrice", line.unitPrice().toPlainString());
            field(out, prefix + "discountAmount", line.discountAmount().toPlainString());
            field(out, prefix + "taxRatePercent",
                    line.taxRatePercent() == null ? null : line.taxRatePercent().toPlainString());
            field(out, prefix + "taxAmount", line.taxAmount().toPlainString());
            field(out, prefix + "lineTotal", line.lineTotal().toPlainString());
        }
        return out.toString();
    }

    /** One line: the name, then {@code -} for a missing value or the length of the text, a colon and the text. */
    private static void field(StringBuilder out, String name, String value) {
        out.append(name).append('=');
        if (value == null) {
            out.append('-');
        } else {
            out.append(value.length()).append(':').append(value);
        }
        out.append('\n');
    }

    public UUID id() {
        return id;
    }

    public FiscalDocumentType documentType() {
        return range.documentType();
    }

    public FiscalDocumentStatus status() {
        return FiscalDocumentStatus.ISSUED;
    }

    public UUID caiRangeId() {
        return range.id();
    }

    public FiscalDocumentNumber number() {
        return number;
    }

    public String cai() {
        return range.cai();
    }

    public long authorizedFrom() {
        return range.rangeFrom();
    }

    public long authorizedTo() {
        return range.rangeTo();
    }

    public LocalDate issuanceDeadline() {
        return range.issuanceDeadline();
    }

    public Instant issuedAt() {
        return issuedAt;
    }

    public DocumentIssuer issuer() {
        return issuer;
    }

    public DocumentReceiver receiver() {
        return receiver;
    }

    public UUID paymentId() {
        return paymentId;
    }

    public UUID issuedBy() {
        return issuedBy;
    }

    public CurrencyCode currency() {
        return currency;
    }

    public List<FiscalDocumentLine> lines() {
        return lines;
    }

    public Money subtotal() {
        return subtotal;
    }

    public Money discountTotal() {
        return discountTotal;
    }

    public Money taxTotal() {
        return taxTotal;
    }

    public Money grandTotal() {
        return grandTotal;
    }
}
