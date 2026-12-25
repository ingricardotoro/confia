package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import com.confia.invoicing.domain.InvoiceVoidStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * A void request as the web layer may see it: what was asked and why, who asked, the status derived at the moment of the reading
 * (pending, approved, rejected or expired after 72 hours), and the decision when there is one. The text of the reason may name a person,
 * so {@code toString} leaves it out.
 */
public record InvoiceVoidRequestView(UUID id, UUID invoiceId, String invoiceNumber, UUID paymentId, UUID issuedBy,
        String reasonCode, String reasonText, UUID requestedBy, Instant requestedAt, Instant expiresAt, InvoiceVoidStatus status,
        Decision decision) {

    /** The derived status as text, for the web layer, which does not name the types of the domain. */
    public String statusCode() {
        return status.name();
    }

    /** What the decision decided: {@code APPROVED} or {@code REJECTED}, by whom and when. */
    public record Decision(String outcome, UUID decidedBy, Instant decidedAt) {
    }

    /** The view of the file at {@code now}, the clock of the database. */
    static InvoiceVoidRequestView of(InvoiceVoidFile file, Instant now) {
        InvoiceVoidRequest request = file.request();
        InvoiceVoidDecision made = request.decision().orElse(null);
        return new InvoiceVoidRequestView(request.id(), request.invoiceId(), file.invoiceNumber(), file.paymentId(), file.issuedBy(),
                request.reason().code(), request.reasonText(), request.requestedBy(), request.requestedAt(), request.expiresAt(),
                request.status(now), made == null ? null : new Decision(made.outcome().code(), made.decidedBy(), made.decidedAt()));
    }

    @Override
    public String toString() {
        return "InvoiceVoidRequestView[id=" + id + ", invoiceId=" + invoiceId + ", status=" + status + "]";
    }
}
