package com.confia.invoicing.application;

import java.util.Set;
import java.util.UUID;

/**
 * What narrows the list of void requests: the derived status ({@code PENDING}, {@code APPROVED}, {@code REJECTED} or {@code EXPIRED}),
 * or {@code null} for every one; the invoice they are about, or {@code null}; and the payments the reader may see, or {@code null} when
 * it may see every one (a cashier sees the requests about the invoices of the payments it registered).
 */
public record InvoiceVoidFilter(String status, UUID invoiceId, Set<UUID> readablePayments) {

    /** The fields a list may be sorted by. */
    public static final Set<String> SORT_FIELDS = Set.of("requestedAt");
}
