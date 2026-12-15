package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The request to refund credit already reached an end the operation cannot follow: it was approved or rejected before, it was
 * cancelled or it was delivered. Published to clients as the Problem Details code {@code credit-refund-already-decided}.
 */
public final class CreditRefundAlreadyDecidedException extends DomainException {

    public static final String CODE = "credit-refund-already-decided";

    public CreditRefundAlreadyDecidedException() {
        super(CODE, "the credit refund request was already decided, cancelled or delivered");
    }
}
