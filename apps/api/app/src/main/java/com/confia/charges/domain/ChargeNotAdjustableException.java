package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/** The charge is voided, so it owes nothing and is not adjusted. Published to clients as the Problem Details code {@code charge-not-adjustable}. */
public final class ChargeNotAdjustableException extends DomainException {

    public static final String CODE = "charge-not-adjustable";

    public ChargeNotAdjustableException() {
        super(CODE, "the charge is not adjustable");
    }
}
