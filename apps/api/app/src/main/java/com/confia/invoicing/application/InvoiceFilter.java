package com.confia.invoicing.application;

import java.util.Set;
import java.util.UUID;

/**
 * What narrows the list of invoices: the payment they were issued for, or {@code null} for every one, and the payments the reader may
 * see, or {@code null} when it may see every one (a cashier sees the invoices of the payments it registered).
 */
public record InvoiceFilter(UUID paymentId, Set<UUID> readablePayments) {
}
