/**
 * The public API of {@code cashbox} for the modules that collect cash: {@link com.confia.cashbox.application.api.CashPayments},
 * which leaves a {@code payment_in} movement in the open session of the cashier INSIDE the database transaction of the caller
 * (docs/cortes/payments-register.md), with the plain types it takes and answers (no type of the cashbox domain crosses the
 * boundary), and {@link com.confia.cashbox.application.api.CashPaymentReversals}, which asks whether the session of a cash
 * payment is still open and takes the money back out of it with a {@code payment_out} movement when the reversal of the payment is
 * approved (docs/cortes/payments-reversal.md), and {@link com.confia.cashbox.application.api.CashRefunds}, which leaves a {@code refund_out}
 * movement in the open session of the cashier who hands over the cash of a refund of credit (docs/cortes/payments-credit-refund.md).
 *
 * <p><b>{@code @NamedInterface("api")}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumer is {@code payments}, whose cash registration needs the open session of the cashier and writes the
 * movement in the same transaction as the payment and its posting, and whose reversal of a cash payment needs the session where it was collected and whose delivery of a cash refund writes the movement of the cashier. This package is a nested one so the rest of {@code
 * cashbox.application} stays internal to the module.
 */
@org.springframework.modulith.NamedInterface("api")
package com.confia.cashbox.application.api;
