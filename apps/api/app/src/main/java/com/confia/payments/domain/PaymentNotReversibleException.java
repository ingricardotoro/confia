package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/** Only a confirmed payment is reversed, once (a declared or rejected one is rejected, not reversed). Published to clients as the Problem Details code {@code payment-not-reversible}. */
public final class PaymentNotReversibleException extends DomainException {

    public static final String CODE = "payment-not-reversible";

    public PaymentNotReversibleException() {
        super(CODE, "only a confirmed payment that was not reversed can be reversed");
    }
}
