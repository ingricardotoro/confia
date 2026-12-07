package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/** The request for an adjustment was already approved or rejected, by this request or by another one. Published to clients as the Problem Details code {@code adjustment-already-decided}. */
public final class AdjustmentAlreadyDecidedException extends DomainException {

    public static final String CODE = "adjustment-already-decided";

    public AdjustmentAlreadyDecidedException() {
        super(CODE, "the adjustment request was already decided");
    }
}
