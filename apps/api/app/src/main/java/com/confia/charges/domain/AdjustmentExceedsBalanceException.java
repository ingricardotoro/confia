package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/** The amount of an adjustment is above what is outstanding on the charge, at the request or when it is approved. Published to clients as the Problem Details code {@code adjustment-exceeds-balance}. */
public final class AdjustmentExceedsBalanceException extends DomainException {

    public static final String CODE = "adjustment-exceeds-balance";

    public AdjustmentExceedsBalanceException() {
        super(CODE, "the adjustment exceeds what is outstanding on the charge");
    }
}
