/**
 * The {@code cashbox} capability: the cash sessions of the cashiers (docs/cortes/cashbox-sessions.md, F4 cut 1). A cashier opens
 * its session with a float, records deposits, withdrawals and adjustments, and closes it declaring the physical count; the server
 * computes the expected cash and the difference, and a difference needs a reason and the approval of someone other than the
 * cashier (INV-21, INV-22, INV-23). Movements, closes and approvals are insert-only; the status of the session only moves
 * forward, with the record that justifies each move, and the database refuses everything else.
 *
 * <p>Cut 2 of F4 (docs/cortes/payments-register.md) adds the {@code payment_in} movement, which only a cash payment of {@code payments}
 * writes, through the published API {@code CashPayments}, in the transaction of the payment; it adds cash like a deposit and the
 * formula of the expected amount does not change.
 *
 * <p>Cut 3 of the payments (docs/cortes/payments-reversal.md) adds the {@code payment_out} movement, which only the approval of the reversal
 * of a cash payment writes, through the published API {@code CashPaymentReversals}, in the transaction of the reversal and in the session
 * where the money was collected while it is still open; it subtracts like a withdrawal, written by the approver, and the expected amount
 * never ends below zero.
 *
 * <p>Cut 6 of the payments (docs/cortes/payments-credit-refund.md) adds the {@code refund_out} movement, which only the delivery of a cash refund
 * of credit writes, through the published API {@code CashRefunds}, in the transaction of the delivery and in the open session of the cashier who hands
 * the money over; it subtracts like a withdrawal and the expected amount never ends below zero.
 *
 * <p>Out of scope: the count by denomination, physical drawers and the accounting entries of the cash (the posting of the
 * cash is made by {@code payments}, not by this module).
 */
package com.confia.cashbox;
