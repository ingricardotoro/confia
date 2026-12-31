/**
 * The public API of {@code payments} for the modules that invoice what was paid: {@link
 * com.confia.payments.application.api.InvoiceablePayments}, the read of a payment with the charges it was applied to, which also
 * takes the lock of the payment row, and {@link com.confia.payments.application.api.InvoicedPayments}, the port that {@code
 * invoicing} IMPLEMENTS to tell {@code payments} whether a payment already has an issued invoice
 * (docs/cortes/invoicing-invoice-issuance.md), with the plain types they take and answer (no type of the payments domain crosses the
 * boundary), and {@link com.confia.payments.application.api.CreditNoteCredits}, the port that {@code invoicing} CALLS to leave the student the credit of a credit note
 * (docs/cortes/invoicing-credit-notes.md): a confirmed row of source credit note that the flows that apply, transfer and refund credit read like any other,
 * with the plain types they take and answer (no type of the payments domain crosses the boundary), and {@link
 * com.confia.payments.application.api.OutstandingCharges}, the read of what the active charges of a student stand at (total, paid, adjusted), which {@code
 * collections} uses to simulate the late fee (docs/cortes/collections-dunning-rules.md).
 *
 * <p><b>{@code @NamedInterface("api")}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumers are {@code collections}, whose simulation of the late fee reads the charges of a student through {@code OutstandingCharges}, and {@code invoicing}, whose issuance of an invoice reads the confirmed payment and its allocations, whose
 * issuance of a credit note reads the student of the payment and records its credit through {@code CreditNoteCredits}, and
 * whose adapter implements {@code InvoicedPayments}. The port runs the other way round on purpose: {@code payments} knows this
 * interface and {@code invoicing} implements it, so the module graph has no cycle ({@code invoicing} reads the payments, never the
 * other way round), as {@code ChargePayments} does between {@code charges} and {@code payments}. This package is a nested one so the
 * rest of {@code payments.application} stays internal to the module.
 */
@org.springframework.modulith.NamedInterface("api")
package com.confia.payments.application.api;
