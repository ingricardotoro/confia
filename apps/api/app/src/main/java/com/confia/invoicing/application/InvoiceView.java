package com.confia.invoicing.application;

import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.FiscalDocumentLine;
import com.confia.invoicing.domain.FiscalDocumentNumber;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * An issued invoice as the web layer may see it: the number in its four segments and formatted, what the SAR authorized as it was
 * when the document was issued, the issuer, the receiver, the lines, the exact totals and the hash of the content. The amounts are
 * exact; the web layer rounds them for presentation.
 *
 * <p>The RTN of the receiver is not here, nor can it be: it is stored encrypted by column and a guardian's RTN is never shown by the
 * registry either, so this view says only whether the document carries one. The name of the receiver is a personal datum, so {@code
 * toString} shows neither it nor the issuer.
 */
public record InvoiceView(UUID id, String documentType, String status, UUID caiRangeId, String number,
        String establishmentCode, String emissionPointCode, String typeCode, long sequenceNumber, String cai,
        long authorizedFrom, long authorizedTo, LocalDate issuanceDeadline, Instant issuedAt, Issuer issuer,
        String receiverName, boolean receiverHasRtn, Money subtotal, Money discountTotal, Money taxTotal,
        Money grandTotal, UUID paymentId, String contentHash, UUID issuedBy, List<Line> lines,
        List<CreditNoteSummary> creditNotes, InvoiceVoidRequestView voidRequest) {

    public InvoiceView {
        lines = List.copyOf(lines);
        creditNotes = List.copyOf(creditNotes);
    }

    /** The issuer as the document copied it. */
    public record Issuer(String name, String rtn, String address) {
    }

    /**
     * One line of the invoice; {@code taxRatePercent} is {@code null} for an exempt line. {@code uncreditedTotal} is what the credit notes
     * issued so far leave of {@code lineTotal} to be credited (INV-29): the whole line while no note touched it.
     */
    public record Line(int lineNumber, UUID chargeId, String description, int quantity, Money unitPrice,
            Money discountAmount, Percentage taxRatePercent, Money taxAmount, Money lineTotal, Money uncreditedTotal) {

        static Line of(FiscalDocumentLine line) {
            return new Line(line.lineNumber(), line.chargeId(), line.description(), line.quantity(), line.unitPrice(),
                    line.discountAmount(), line.taxRatePercent(), line.taxAmount(), line.lineTotal(), line.lineTotal());
        }
    }

    /** The view of a document that was just built, with the hash that was computed for it. */
    static InvoiceView of(FiscalDocument document, String contentHash) {
        FiscalDocumentNumber number = document.number();
        return new InvoiceView(document.id(), document.documentType().code(), document.status().code(),
                document.caiRangeId(), number.format(), number.establishmentCode(), number.emissionPointCode(),
                number.typeCode(), number.sequenceNumber(), document.cai(), document.authorizedFrom(),
                document.authorizedTo(), document.issuanceDeadline(), document.issuedAt(),
                new Issuer(document.issuer().name(), document.issuer().rtn(), document.issuer().address()),
                document.receiver().name(), document.receiver().rtn() != null, document.subtotal(),
                document.discountTotal(), document.taxTotal(), document.grandTotal(), document.paymentId(), contentHash,
                document.issuedBy(), document.lines().stream().map(Line::of).toList(), List.of(), null);
    }

    /** The same invoice with its latest void request, which the detail adds and the stored document does not carry. */
    public InvoiceView withVoidRequest(InvoiceVoidRequestView latest) {
        return new InvoiceView(id, documentType, status, caiRangeId, number, establishmentCode, emissionPointCode, typeCode,
                sequenceNumber, cai, authorizedFrom, authorizedTo, issuanceDeadline, issuedAt, issuer, receiverName, receiverHasRtn,
                subtotal, discountTotal, taxTotal, grandTotal, paymentId, contentHash, issuedBy, lines, creditNotes, latest);
    }

    @Override
    public String toString() {
        return "InvoiceView[id=" + id + ", number=" + number + ", paymentId=" + paymentId + ", status=" + status + "]";
    }
}
