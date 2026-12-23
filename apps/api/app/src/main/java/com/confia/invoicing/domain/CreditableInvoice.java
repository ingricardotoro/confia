package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The invoice a credit note is built from: its identity, its state, who issued it, the payment it invoices and its lines with
 * what earlier notes credited of each. It is what the use case loads; the domain never reads it from anywhere.
 *
 * @param status {@code ISSUED} or {@code CREDITED} for an invoice that can be credited; {@code VOIDED} is refused by the note
 */
public record CreditableInvoice(UUID id, FiscalDocumentType type, FiscalDocumentStatus status, UUID issuedBy, UUID paymentId,
        List<CreditableLine> lines) {

    /**
     * @throws InvalidFiscalDocumentException when the document is not an invoice, has no line or repeats a line
     * @throws CurrencyMismatchException when the lines are not all in one currency
     */
    public CreditableInvoice {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(issuedBy, "issuedBy");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(lines, "lines");
        if (type != FiscalDocumentType.INVOICE || lines.isEmpty()) {
            throw new InvalidFiscalDocumentException();
        }
        CurrencyCode currency = lines.getFirst().line().lineTotal().currency();
        Set<UUID> seen = new HashSet<>();
        for (CreditableLine line : lines) {
            if (line.line().lineTotal().currency() != currency) {
                throw new CurrencyMismatchException(currency, line.line().lineTotal().currency());
            }
            if (!seen.add(line.lineId())) {
                throw new InvalidFiscalDocumentException();
            }
        }
        lines = List.copyOf(lines);
    }

    /** The currency of the invoice, the one of every line. */
    public CurrencyCode currency() {
        return lines.getFirst().line().lineTotal().currency();
    }

    /** The line with this identifier, when the invoice has it. */
    public Optional<CreditableLine> line(UUID lineId) {
        return lines.stream().filter(line -> line.lineId().equals(lineId)).findFirst();
    }
}
