package com.confia.invoicing.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * The invoice a void request is about: its identity, state, issuer, the moment it was issued and whether credit notes of it
 * exist. It is what the use case loads; the domain never reads it from anywhere.
 *
 * @param status the status as stored; only {@code ISSUED} without credit notes can be voided
 */
public record VoidableInvoice(UUID id, FiscalDocumentType type, FiscalDocumentStatus status, UUID issuedBy, Instant issuedAt,
        boolean hasCreditNotes) {

    /** @throws InvalidFiscalDocumentException when the document is not an invoice */
    public VoidableInvoice {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(issuedBy, "issuedBy");
        Objects.requireNonNull(issuedAt, "issuedAt");
        if (type != FiscalDocumentType.INVOICE) {
            throw new InvalidFiscalDocumentException();
        }
        issuedAt = issuedAt.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * @throws FiscalDocumentAlreadyVoidedException when it is voided
     * @throws InvoiceHasCreditNotesException when it is credited or has credit notes
     */
    void requireVoidable() {
        if (status == FiscalDocumentStatus.VOIDED) {
            throw new FiscalDocumentAlreadyVoidedException();
        }
        if (status == FiscalDocumentStatus.CREDITED || hasCreditNotes) {
            throw new InvoiceHasCreditNotesException();
        }
    }

    /** Whether the moment falls on the Honduras calendar day of the issuance and not before it. */
    boolean sameFiscalDay(Instant moment) {
        return !moment.isBefore(issuedAt) && FiscalCalendar.dayOf(moment).equals(FiscalCalendar.dayOf(issuedAt));
    }
}
