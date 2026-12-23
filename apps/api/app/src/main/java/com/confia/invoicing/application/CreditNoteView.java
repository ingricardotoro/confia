package com.confia.invoicing.application;

import com.confia.invoicing.domain.CreditNote;
import com.confia.invoicing.domain.CreditNoteLine;
import com.confia.invoicing.domain.FiscalDocumentNumber;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * An issued credit note as the web layer may see it (docs/cortes/invoicing-credit-notes.md): the number, the CAI as it was, the issuer,
 * the receiver (as the invoice had it), the invoice it corrects, the reason, the lines with the line of the invoice each credits, and the
 * exact totals. PROVISIONAL like every fiscal value (risk R02). The amounts are exact; the web layer rounds them for presentation.
 *
 * <p>Like the invoice it never carries the RTN of the receiver, only whether there is one. The free text of the reason may name a
 * person, so neither it nor the names reach {@code toString}.
 *
 * @param reasonText the words of the person, {@code null} when none were given
 */
public record CreditNoteView(UUID id, String documentType, String status, UUID caiRangeId, String number,
        String establishmentCode, String emissionPointCode, String typeCode, long sequenceNumber, String cai,
        long authorizedFrom, long authorizedTo, LocalDate issuanceDeadline, Instant issuedAt, InvoiceView.Issuer issuer,
        String receiverName, boolean receiverHasRtn, Money subtotal, Money discountTotal, Money taxTotal, Money grandTotal,
        UUID paymentId, UUID originalInvoiceId, String originalInvoiceNumber, String reason, String reasonText,
        String contentHash, UUID issuedBy, List<Line> lines) {

    public CreditNoteView {
        lines = List.copyOf(lines);
    }

    /** One line of the note: the line of the invoice it credits, and the same content every document line has. */
    public record Line(int lineNumber, int originalLineNumber, UUID chargeId, String description, int quantity,
            Money unitPrice, Money discountAmount, Percentage taxRatePercent, Money taxAmount, Money lineTotal) {
    }

    /**
     * The view of a note that was just built, with the hash that was computed for it.
     *
     * @param originalInvoiceNumber the formatted number of the invoice, which the domain note does not carry
     * @param originalLineNumbers the position in the invoice of the line each line of the note credits, by identifier of that line
     */
    static CreditNoteView of(CreditNote note, String contentHash, String originalInvoiceNumber,
            java.util.Map<UUID, Integer> originalLineNumbers) {
        FiscalDocumentNumber number = note.number();
        List<Line> lines = note.lines().stream().map((CreditNoteLine credited) -> new Line(credited.line().lineNumber(),
                originalLineNumbers.get(credited.originalLineId()), credited.line().chargeId(),
                credited.line().description(), credited.line().quantity(), credited.line().unitPrice(),
                credited.line().discountAmount(), credited.line().taxRatePercent(), credited.line().taxAmount(),
                credited.line().lineTotal())).toList();
        return new CreditNoteView(note.id(), note.documentType().code(), note.status().code(), note.caiRangeId(),
                number.format(), number.establishmentCode(), number.emissionPointCode(), number.typeCode(),
                number.sequenceNumber(), note.cai(), note.authorizedFrom(), note.authorizedTo(), note.issuanceDeadline(),
                note.issuedAt(),
                new InvoiceView.Issuer(note.issuer().name(), note.issuer().rtn(), note.issuer().address()),
                note.receiver().name(), note.receiver().rtn() != null, note.subtotal(), note.discountTotal(), note.taxTotal(),
                note.grandTotal(), note.paymentId(), note.originalInvoiceId(), originalInvoiceNumber, note.reason().code(),
                note.reasonText(), contentHash, note.issuedBy(), lines);
    }

    @Override
    public String toString() {
        return "CreditNoteView[id=" + id + ", number=" + number + ", originalInvoiceId=" + originalInvoiceId + "]";
    }
}
