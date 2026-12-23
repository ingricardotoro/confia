package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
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
 * The credit note of an issued invoice (docs/02-modelo-de-dominio.md, {@code CreditNote}, a {@code FiscalDocument} of type
 * credit note; docs/cortes/invoicing-credit-notes.md). It corrects the invoice in whole or in part, line by line: each line names
 * the line of the invoice it credits and the total it credits of it. Like the invoice it is built whole, with the number the
 * range of credit notes gave, the issuer and the receiver as they were, its lines and its exact totals (INV-30), with a
 * deterministic canonical content (it names the original invoice, each original line and the reason) that is hashed with SHA-256
 * outside the domain, and the database refuses to change it afterwards (INV-25).
 *
 * <p>What a line credits (INV-29): an amount above zero and at most what earlier notes left of the invoice line. The tax and the
 * discount are the ones of the invoice line times the amount over the total of the line, rounded ONCE to the minor unit with
 * {@code HALF_UP} from the exact quotient (the rule of {@link FiscalDocumentLine}); the price before discount is what is left:
 * the amount, less that tax, plus that discount. Two corrections keep the notes of a line adding up to the line:
 * <ul>
 * <li>a line whose amount is its whole remainder credits exactly the tax and the discount that are left, with no proportion
 * (so the sum of the notes of a line is the line, whatever each one rounded);</li>
 * <li>the rounding difference across the lines of ONE note goes to the last of its lines that is not credited whole and can take
 * it: the tax (and the discount) of the note is the exact sum of the shares of those lines rounded once, and that line takes what
 * the other lines' roundings left over, as long as it stays within what is left of its tax and discount and keeps a base above
 * zero and within the base that is left; when no line can, each keeps its own rounding.</li>
 * </ul>
 * A line always fits what the database accepts at commit (V53): its tax, discount and base never exceed what earlier notes left of
 * them, and its base is above zero; otherwise the request is refused with {@link CreditNoteExceedsUncreditedException}.
 * The totals are the exact sums of the lines: {@code subtotal} the sum of {@code unitPrice x quantity}, {@code discountTotal}
 * and {@code taxTotal} the sums, {@code grandTotal = subtotal - discountTotal + taxTotal}, the amount credited.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (risk R02): crediting by line, the proration of the tax and the discount, the two
 * corrections above, the catalog of reasons ({@link CreditNoteReason}) and the type code of the number ({@link
 * FiscalDocumentNumber#CREDIT_NOTE_TYPE_CODE}). No real note is issued until they are validated.
 */
public final class CreditNote {

    private static final String CANONICAL_HEADER = "confia-credit-note/v1";
    /** Digits kept by the exact quotients that are added before rounding once (far below a cent, so a sum rounds as the exact one). */
    private static final int EXACT_SCALE = 10;

    /** The longest text that says which reason it is. */
    public static final int MAX_REASON_TEXT = 500;

    private final UUID id;
    private final CaiRange range;
    private final FiscalDocumentNumber number;
    private final Instant issuedAt;
    private final DocumentIssuer issuer;
    private final DocumentReceiver receiver;
    private final UUID paymentId;
    private final UUID originalInvoiceId;
    private final CreditNoteReason reason;
    private final String reasonText;
    private final UUID issuedBy;
    private final CurrencyCode currency;
    private final List<CreditNoteLine> lines;
    private final boolean completesInvoice;
    private final Money subtotal;
    private final Money discountTotal;
    private final Money taxTotal;
    private final Money grandTotal;
    private final String canonicalContent;

    private CreditNote(UUID id, CaiRange range, FiscalDocumentNumber number, Instant issuedAt, DocumentIssuer issuer,
            DocumentReceiver receiver, CreditableInvoice original, CreditNoteReason reason, String reasonText, UUID issuedBy,
            List<CreditNoteLine> lines, boolean completesInvoice) {
        this.id = id;
        this.range = range;
        this.number = number;
        this.issuedAt = issuedAt;
        this.issuer = issuer;
        this.receiver = receiver;
        this.paymentId = original.paymentId();
        this.originalInvoiceId = original.id();
        this.reason = reason;
        this.reasonText = reasonText;
        this.issuedBy = issuedBy;
        this.currency = original.currency();
        this.lines = lines;
        this.completesInvoice = completesInvoice;
        Money subtotalSum = Money.zero(currency);
        Money discountSum = Money.zero(currency);
        Money taxSum = Money.zero(currency);
        for (CreditNoteLine credited : lines) {
            FiscalDocumentLine line = credited.line();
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
     * Builds the credit note of an invoice from the correlative just taken and what was asked of each line.
     *
     * @param allocation the number taken and the range after taking it, from {@link CaiRange#allocate}; the range is one of
     *        credit notes
     * @param original the invoice with what earlier notes credited of each line
     * @param issuer the issuer as it is now, {@code receiver} the one of the invoice
     * @param requested the amount to credit of each line, at least one, no line twice
     * @param reasonText the words of the person, required for {@link CreditNoteReason#OTHER}; blank is no text
     * @param issuedBy the person who issues the note, never the one who issued the invoice
     * @param issuedAt kept to the microsecond, like the database keeps it
     * @throws InvalidFiscalDocumentException when the range is not one of credit notes, nothing is asked, a line is unknown or
     *         repeated, a text is malformed
     * @throws CreditNoteInvoiceVoidedException when the invoice was voided
     * @throws CreditNoteSameActorException when {@code issuedBy} issued the invoice
     * @throws CreditNoteReasonRequiredException when the reason is {@code OTHER} and there is no text
     * @throws CurrencyMismatchException when an amount is not in the currency of the invoice
     * @throws CreditNoteExceedsUncreditedException when an amount is above what is left of its line
     */
    public static CreditNote issue(UUID id, CaiRangeAllocation allocation, CreditableInvoice original, DocumentIssuer issuer,
            DocumentReceiver receiver, List<CreditRequestLine> requested, CreditNoteReason reason, String reasonText,
            UUID issuedBy, Instant issuedAt) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(requested, "requested");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(issuedBy, "issuedBy");
        Objects.requireNonNull(issuedAt, "issuedAt");
        CaiRange range = allocation.range();
        if (range.documentType() != FiscalDocumentType.CREDIT_NOTE || requested.isEmpty()) {
            throw new InvalidFiscalDocumentException();
        }
        if (original.status() == FiscalDocumentStatus.VOIDED) {
            throw new CreditNoteInvoiceVoidedException();
        }
        if (issuedBy.equals(original.issuedBy())) {
            throw new CreditNoteSameActorException();
        }
        String text = cleanText(reason, reasonText);
        FiscalDocumentNumber number = FiscalDocumentNumber.of(range.documentType(), range.establishmentCode(),
                range.emissionPointCode(), allocation.number());
        List<CreditNoteLine> built = buildLines(original, requested);
        return new CreditNote(id, range, number, issuedAt.truncatedTo(ChronoUnit.MICROS), issuer, receiver, original, reason,
                text, issuedBy, List.copyOf(built), completes(original, requested));
    }

    private static String cleanText(CreditNoteReason reason, String text) {
        String stripped = text == null ? "" : text.strip();
        if (stripped.isEmpty()) {
            if (reason.requiresText()) {
                throw new CreditNoteReasonRequiredException();
            }
            return null;
        }
        return FiscalText.clean(stripped, MAX_REASON_TEXT);
    }

    private static List<CreditNoteLine> buildLines(CreditableInvoice original, List<CreditRequestLine> requested) {
        CurrencyCode currency = original.currency();
        int count = requested.size();
        CreditableLine[] targets = new CreditableLine[count];
        Money[] amounts = new Money[count];
        Money[] taxes = new Money[count];
        Money[] discounts = new Money[count];
        List<Integer> partial = new ArrayList<>();
        Money partialTax = Money.zero(currency);
        Money partialDiscount = Money.zero(currency);
        BigDecimal exactTax = BigDecimal.ZERO;
        BigDecimal exactDiscount = BigDecimal.ZERO;
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            CreditRequestLine asked = requested.get(i);
            CreditableLine target = original.line(asked.lineId()).orElseThrow(InvalidFiscalDocumentException::new);
            if (!seen.add(asked.lineId())) {
                throw new InvalidFiscalDocumentException();
            }
            Money amount = asked.amount();
            if (amount.currency() != currency) {
                throw new CurrencyMismatchException(currency, amount.currency());
            }
            if (amount.isGreaterThan(target.remainingTotal())) {
                throw new CreditNoteExceedsUncreditedException();
            }
            targets[i] = target;
            amounts[i] = amount;
            if (amount.equals(target.remainingTotal())) {
                taxes[i] = target.remainingTax();
                discounts[i] = target.remainingDiscount();
                if (!fits(target, amount, taxes[i], discounts[i], true)) {
                    throw new CreditNoteExceedsUncreditedException();
                }
            } else {
                FiscalDocumentLine invoiced = target.line();
                BigDecimal taxShare = exactShare(invoiced.taxAmount(), amount, invoiced.lineTotal());
                BigDecimal discountShare = exactShare(invoiced.discountAmount(), amount, invoiced.lineTotal());
                Money[] fitted = fit(target, amount, atMost(toMinorUnit(taxShare, currency), target.remainingTax()),
                        atMost(toMinorUnit(discountShare, currency), target.remainingDiscount()));
                taxes[i] = fitted[0];
                discounts[i] = fitted[1];
                exactTax = exactTax.add(taxShare);
                exactDiscount = exactDiscount.add(discountShare);
                partialTax = partialTax.add(taxes[i]);
                partialDiscount = partialDiscount.add(discounts[i]);
                partial.add(i);
            }
        }
        absorb(taxes, discounts, amounts, targets, partial, toMinorUnit(exactTax, currency).subtract(partialTax), true);
        absorb(taxes, discounts, amounts, targets, partial, toMinorUnit(exactDiscount, currency).subtract(partialDiscount),
                false);
        List<CreditNoteLine> built = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            FiscalDocumentLine invoiced = targets[i].line();
            Money unitPrice = amounts[i].subtract(taxes[i]).add(discounts[i]);
            built.add(new CreditNoteLine(targets[i].lineId(),
                    new FiscalDocumentLine(invoiced.chargeId(), i + 1, invoiced.description(), FiscalDocumentLine.ONE_UNIT,
                            unitPrice, discounts[i], invoiced.taxRatePercent(), taxes[i], amounts[i])));
        }
        return built;
    }

    /**
     * What the database accepts of a line of a note (V53): the tax and the discount within what is left of them, and the base
     * (amount, less tax, plus discount) above zero and within the base that is left. A line that is not credited whole also leaves
     * at least one minor unit of base, so that what is left of its total can always be credited by a closing note (a line with
     * total left and no base left could never be closed, its base would have to be zero).
     */
    private static boolean fits(CreditableLine target, Money amount, Money tax, Money discount, boolean whole) {
        Money base = amount.subtract(tax).add(discount);
        Money room = whole ? target.remainingBase() : target.remainingBase().subtract(oneMinorUnit(amount));
        return !tax.isNegative() && !tax.isGreaterThan(target.remainingTax()) && !discount.isNegative()
                && !discount.isGreaterThan(target.remainingDiscount()) && base.isPositive() && !base.isGreaterThan(room);
    }

    /**
     * The proportional tax and discount of a line, moved the least that makes the line fit when earlier roundings left less base
     * than the proportion needs (tax up and discount down) or no base at all (tax down and discount up).
     *
     * @throws CreditNoteExceedsUncreditedException when no tax and discount within what is left make the line fit
     */
    private static Money[] fit(CreditableLine target, Money amount, Money tax, Money discount) {
        Money base = amount.subtract(tax).add(discount);
        // What the line may take of its base: all but a minor unit, which it leaves for the note that closes it.
        Money left = target.remainingBase().subtract(oneMinorUnit(amount));
        if (base.isGreaterThan(left)) {
            Money need = base.subtract(left);
            Money raise = atMost(need, target.remainingTax().subtract(tax));
            tax = tax.add(raise);
            discount = discount.subtract(atMost(need.subtract(raise), discount));
        } else if (!base.isPositive()) {
            Money need = oneMinorUnit(amount).subtract(base);
            Money lower = atMost(need, tax);
            tax = tax.subtract(lower);
            discount = discount.add(atMost(need.subtract(lower), target.remainingDiscount().subtract(discount)));
        }
        if (!fits(target, amount, tax, discount, false)) {
            throw new CreditNoteExceedsUncreditedException();
        }
        return new Money[] {tax, discount};
    }

    /**
     * Gives the rounding difference of the note (the exact sum of the shares rounded once, less the sum of the rounded shares) to
     * the last line that is not credited whole and can take all of it and still fit; when none can, the lines keep their own
     * rounding, which is a valid note too.
     */
    private static void absorb(Money[] taxes, Money[] discounts, Money[] amounts, CreditableLine[] targets, List<Integer> partial,
            Money gap, boolean tax) {
        if (gap.isZero()) {
            return;
        }
        for (int k = partial.size() - 1; k >= 0; k--) {
            int i = partial.get(k);
            Money adjusted = (tax ? taxes[i] : discounts[i]).add(gap);
            if (fits(targets[i], amounts[i], tax ? adjusted : taxes[i], tax ? discounts[i] : adjusted, false)) {
                if (tax) {
                    taxes[i] = adjusted;
                } else {
                    discounts[i] = adjusted;
                }
                return;
            }
        }
    }

    private static Money oneMinorUnit(Money like) {
        return Money.of(BigDecimal.ONE.movePointLeft(like.currency().minorUnitDigits()), like.currency());
    }

    /** {@code part x amount / whole}, exact to {@value #EXACT_SCALE} digits. */
    private static BigDecimal exactShare(Money part, Money amount, Money whole) {
        return part.amount().multiply(amount.amount()).divide(whole.amount(), EXACT_SCALE, RoundingMode.HALF_UP);
    }

    private static Money toMinorUnit(BigDecimal share, CurrencyCode currency) {
        return Money.of(share.setScale(currency.minorUnitDigits(), RoundingMode.HALF_UP), currency);
    }

    private static Money atMost(Money amount, Money limit) {
        return amount.isGreaterThan(limit) ? limit : amount;
    }

    /** Nothing is left of any line of the invoice: the note credits the whole remainder of every line that had one. */
    private static boolean completes(CreditableInvoice original, List<CreditRequestLine> requested) {
        return original.lines().stream().allMatch(line -> line.remainingTotal().isZero() || requested.stream()
                .anyMatch(asked -> asked.lineId().equals(line.lineId()) && asked.amount().equals(line.remainingTotal())));
    }

    /**
     * The structured content in one fixed form, the input of the content hash (INV-25): the form of the invoice
     * ({@link FiscalDocument#canonicalContent()}) under its own header, with the original invoice and the reason after the
     * payment and the original line before the charge of each line. The plain RTN of the receiver is part of it. The domain
     * only produces this text: the hash is computed outside it (see {@code ContentHasher}).
     */
    public String canonicalContent() {
        return canonicalContent;
    }

    private String canonicalize() {
        StringBuilder out = new StringBuilder(1280);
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
        field(out, "originalDocumentId", originalInvoiceId.toString());
        field(out, "creditReason", reason.code());
        field(out, "creditReasonText", reasonText);
        field(out, "issuedBy", issuedBy.toString());
        field(out, "currency", currency.name());
        field(out, "subtotal", subtotal.toPlainString());
        field(out, "discountTotal", discountTotal.toPlainString());
        field(out, "taxTotal", taxTotal.toPlainString());
        field(out, "grandTotal", grandTotal.toPlainString());
        field(out, "lineCount", Integer.toString(lines.size()));
        for (CreditNoteLine credited : lines) {
            FiscalDocumentLine line = credited.line();
            String prefix = "line." + line.lineNumber() + ".";
            field(out, prefix + "originalLineId", credited.originalLineId().toString());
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

    /** The payment of the invoice (the note carries it, V53). */
    public UUID paymentId() {
        return paymentId;
    }

    public UUID originalInvoiceId() {
        return originalInvoiceId;
    }

    public CreditNoteReason reason() {
        return reason;
    }

    /** The words of the person, stripped, or {@code null} when there are none. */
    public String reasonText() {
        return reasonText;
    }

    public UUID issuedBy() {
        return issuedBy;
    }

    public CurrencyCode currency() {
        return currency;
    }

    public List<CreditNoteLine> lines() {
        return lines;
    }

    /** Whether, after this note, nothing is left to credit of any line of the invoice (a total credit note). */
    public boolean completesInvoice() {
        return completesInvoice;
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
