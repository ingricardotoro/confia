package com.confia.invoicing.application;

import com.confia.kernel.Money;
import java.time.Instant;
import java.util.UUID;

/** One row of the list of invoices: enough to find a document and open it. The name of the receiver is not shown by {@code toString}. */
public record InvoiceSummary(UUID id, String number, String status, Instant issuedAt, String receiverName, Money grandTotal,
        UUID paymentId) {

    @Override
    public String toString() {
        return "InvoiceSummary[id=" + id + ", number=" + number + ", status=" + status + "]";
    }
}
