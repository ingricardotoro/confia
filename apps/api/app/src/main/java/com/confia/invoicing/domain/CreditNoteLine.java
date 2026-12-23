package com.confia.invoicing.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * One line of a credit note: its content, with the same identity as every line of a fiscal document
 * ({@code unitPrice x quantity - discountAmount + taxAmount = lineTotal}), and the line of the invoice that it credits.
 *
 * @param originalLineId the line of the original invoice that this line credits
 */
public record CreditNoteLine(UUID originalLineId, FiscalDocumentLine line) {

    public CreditNoteLine {
        Objects.requireNonNull(originalLineId, "originalLineId");
        Objects.requireNonNull(line, "line");
    }
}
