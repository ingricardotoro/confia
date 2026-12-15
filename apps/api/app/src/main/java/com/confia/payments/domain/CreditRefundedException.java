package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * A line of a refund that was approved and not cancelled names the payment, so the payment is not reversed: the credit that was
 * reserved or already paid out is not given back by reversing the payment. Published to clients as the Problem Details code {@code
 * credit-refunded}.
 */
public final class CreditRefundedException extends DomainException {

    public static final String CODE = "credit-refunded";

    public CreditRefundedException() {
        super(CODE, "the credit of the payment was reserved or paid out as a refund and the payment is not reversed");
    }
}
