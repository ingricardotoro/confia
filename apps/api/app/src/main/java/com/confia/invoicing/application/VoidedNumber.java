package com.confia.invoicing.application;

import java.time.Instant;
import java.util.UUID;

/**
 * A number whose invoice is voided, with the decision that backs it. {@code decision} is {@code null} when no APPROVED decision backs
 * the void, which is an unjustified gap. The text of the reason is never read: only its code, because the text may name a person.
 *
 * @param documentNumber the full number, EEE-PPP-TT-CCCCCCCC
 */
public record VoidedNumber(UUID documentId, long sequenceNumber, String documentNumber, Instant issuedAt, Decision decision) {

    /** True when an approved decision backs the void. */
    public boolean justified() {
        return decision != null;
    }

    /** @param decidedBy the staff account that approved the void; @param reasonCode the code of the reason asked for */
    public record Decision(Instant decidedAt, UUID decidedBy, String reasonCode) {
    }
}
