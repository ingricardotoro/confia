package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The amount to transfer is more than the credit balance of the source student can give or more than the sibling owes, so the
 * request would write nothing. Published to clients as the Problem Details code {@code transfer-exceeds-available}.
 */
public final class TransferExceedsAvailableException extends DomainException {

    public static final String CODE = "transfer-exceeds-available";

    public TransferExceedsAvailableException() {
        super(CODE, "the amount is more than the credit of the student or the debt of the sibling");
    }
}
