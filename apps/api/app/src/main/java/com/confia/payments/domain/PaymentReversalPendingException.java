package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/** The payment already has a request for its reversal that nobody decided and that did not expire. Published to clients as the Problem Details code {@code payment-reversal-pending}. */
public final class PaymentReversalPendingException extends DomainException {

    public static final String CODE = "payment-reversal-pending";

    public PaymentReversalPendingException() {
        super(CODE, "the payment already has a pending reversal request");
    }
}
