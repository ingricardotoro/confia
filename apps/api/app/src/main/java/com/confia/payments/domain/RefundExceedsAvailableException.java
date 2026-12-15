package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The amount to refund is more than the credit balance of the student that nothing reserves, so the request would write nothing.
 * Published to clients as the Problem Details code {@code refund-exceeds-available}.
 */
public final class RefundExceedsAvailableException extends DomainException {

    public static final String CODE = "refund-exceeds-available";

    public RefundExceedsAvailableException() {
        super(CODE, "the amount is more than the credit of the student that is available to refund");
    }
}
