package com.confia.invoicing.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * The decision on a void request: one approval or rejection, forever (insert-only in the database). An approval is what moves the
 * invoice to {@code VOIDED}; a rejection leaves it as it was. Neither posts anything to the ledger: issuing the invoice posted
 * nothing, so there is nothing to undo.
 */
public record InvoiceVoidDecision(UUID id, UUID requestId, InvoiceVoidOutcome outcome, UUID decidedBy, Instant decidedAt) {

    public InvoiceVoidDecision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(decidedBy, "decidedBy");
        Objects.requireNonNull(decidedAt, "decidedAt");
        decidedAt = decidedAt.truncatedTo(ChronoUnit.MICROS);
    }

    /** Whether the decision voids the invoice. */
    public boolean approved() {
        return outcome == InvoiceVoidOutcome.APPROVED;
    }

    /** The status the invoice has after this decision: {@code VOIDED} for an approval, the one it had for a rejection. */
    public FiscalDocumentStatus invoiceStatusAfter(FiscalDocumentStatus current) {
        Objects.requireNonNull(current, "current");
        return approved() ? FiscalDocumentStatus.VOIDED : current;
    }
}
