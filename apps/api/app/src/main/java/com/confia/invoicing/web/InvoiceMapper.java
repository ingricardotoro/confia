package com.confia.invoicing.web;

import com.confia.invoicing.application.CreditNoteView;
import com.confia.invoicing.application.InvoiceSummary;
import com.confia.invoicing.application.InvoiceView;

/** Turns what the use cases answer into the explicit DTOs of the API; the amounts are rounded here for presentation, never computed. */
final class InvoiceMapper {

    private InvoiceMapper() {
    }

    static InvoiceResponse toResponse(InvoiceView view) {
        return new InvoiceResponse(view.id(), view.documentType(), view.status(), view.caiRangeId(), view.number(),
                view.establishmentCode(), view.emissionPointCode(), view.typeCode(), view.sequenceNumber(), view.cai(),
                view.authorizedFrom(), view.authorizedTo(), view.issuanceDeadline(), view.issuedAt(),
                new InvoiceResponse.IssuerResponse(view.issuer().name(), view.issuer().rtn(), view.issuer().address()),
                view.receiverName(), view.receiverHasRtn(), InvoiceMoney.of(view.subtotal()),
                InvoiceMoney.of(view.discountTotal()), InvoiceMoney.of(view.taxTotal()), InvoiceMoney.of(view.grandTotal()),
                view.paymentId(), view.contentHash(), view.issuedBy(),
                view.lines().stream().map(line -> new InvoiceLineResponse(line.lineNumber(), line.chargeId(),
                        line.description(), line.quantity(), InvoiceMoney.of(line.unitPrice()),
                        InvoiceMoney.of(line.discountAmount()),
                        line.taxRatePercent() == null ? null : line.taxRatePercent().toPlainString(),
                        InvoiceMoney.of(line.taxAmount()), InvoiceMoney.of(line.lineTotal()),
                        InvoiceMoney.of(line.uncreditedTotal()))).toList(),
                view.creditNotes().stream().map(note -> new CreditNoteSummaryResponse(note.id(), note.number(), note.issuedAt(),
                        InvoiceMoney.of(note.grandTotal()), note.reason())).toList());
    }

    static CreditNoteResponse toResponse(CreditNoteView view) {
        return new CreditNoteResponse(view.id(), view.documentType(), view.status(), view.caiRangeId(), view.number(),
                view.establishmentCode(), view.emissionPointCode(), view.typeCode(), view.sequenceNumber(), view.cai(),
                view.authorizedFrom(), view.authorizedTo(), view.issuanceDeadline(), view.issuedAt(),
                new InvoiceResponse.IssuerResponse(view.issuer().name(), view.issuer().rtn(), view.issuer().address()),
                view.receiverName(), view.receiverHasRtn(), InvoiceMoney.of(view.subtotal()),
                InvoiceMoney.of(view.discountTotal()), InvoiceMoney.of(view.taxTotal()), InvoiceMoney.of(view.grandTotal()),
                view.paymentId(), view.originalInvoiceId(), view.originalInvoiceNumber(), view.reason(), view.reasonText(),
                view.contentHash(), view.issuedBy(),
                view.lines().stream().map(line -> new CreditNoteLineResponse(line.lineNumber(), line.originalLineNumber(),
                        line.chargeId(), line.description(), line.quantity(), InvoiceMoney.of(line.unitPrice()),
                        InvoiceMoney.of(line.discountAmount()),
                        line.taxRatePercent() == null ? null : line.taxRatePercent().toPlainString(),
                        InvoiceMoney.of(line.taxAmount()), InvoiceMoney.of(line.lineTotal()))).toList());
    }

    static InvoiceSummaryResponse toSummary(InvoiceSummary summary) {
        return new InvoiceSummaryResponse(summary.id(), summary.number(), summary.status(), summary.issuedAt(),
                summary.receiverName(), InvoiceMoney.of(summary.grandTotal()), summary.paymentId());
    }
}
