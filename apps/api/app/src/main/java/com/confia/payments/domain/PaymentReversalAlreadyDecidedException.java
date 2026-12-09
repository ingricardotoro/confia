package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/** The request for the reversal was already approved or rejected. Published to clients as the Problem Details code {@code payment-reversal-already-decided}. */
public final class PaymentReversalAlreadyDecidedException extends DomainException {

    public static final String CODE = "payment-reversal-already-decided";

    public PaymentReversalAlreadyDecidedException() {
        super(CODE, "the payment reversal request was already decided");
    }
}
