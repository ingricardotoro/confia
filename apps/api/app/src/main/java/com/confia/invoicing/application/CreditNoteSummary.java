package com.confia.invoicing.application;

import com.confia.kernel.Money;
import java.time.Instant;
import java.util.UUID;

/** A credit note as the detail of its invoice lists it: its number, when it was issued, what it credited and why (the code of the reason). */
public record CreditNoteSummary(UUID id, String number, Instant issuedAt, Money grandTotal, String reason) {
}
