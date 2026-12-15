package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The refund is cancelled or delivered before a person approved it (it is pending or expired). Published to clients as the Problem
 * Details code {@code credit-refund-not-approved}.
 */
public final class CreditRefundNotApprovedException extends DomainException {

    public static final String CODE = "credit-refund-not-approved";

    public CreditRefundNotApprovedException() {
        super(CODE, "the credit refund request is not approved");
    }
}
