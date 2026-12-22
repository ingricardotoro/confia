/**
 * The public API of {@code charges} for the modules that pay them: {@link com.confia.charges.application.api.PayableCharges}, the
 * read-only view of the receivable account and of the active charges of a student, and {@link
 * com.confia.charges.application.api.ChargePayments}, the port that {@code payments} implements to tell {@code charges} what has
 * been paid on a charge (docs/cortes/payments-register.md), with the plain types they take and answer (no type of the charges
 * domain crosses the boundary), and {@link com.confia.charges.application.api.ChargeFiscalSnapshots}, the read-only view of what a
 * charge froze at accrual (concept, period, total, discount, tax and rate) that {@code invoicing} copies into the lines of an invoice
 * (docs/cortes/invoicing-invoice-issuance.md).
 *
 * <p><b>{@code @NamedInterface("api")}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumers are {@code payments}, whose use cases read the active charges of a student to allocate a payment
 * and whose adapter implements {@code ChargePayments}, and {@code invoicing}, whose issuance of an invoice reads the snapshot of each
 * charge the payment was applied to. This package is a nested one so the rest of {@code charges.application}
 * stays internal to the module.
 */
@org.springframework.modulith.NamedInterface("api")
package com.confia.charges.application.api;
