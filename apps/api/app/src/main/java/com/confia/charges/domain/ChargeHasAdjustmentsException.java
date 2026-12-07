package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/** The charge has approved adjustments, so it cannot be voided: its void would reverse what the adjustments already credited. Published to clients as the Problem Details code {@code charge-has-adjustments}. */
public final class ChargeHasAdjustmentsException extends DomainException {

    public static final String CODE = "charge-has-adjustments";

    public ChargeHasAdjustmentsException() {
        super(CODE, "a charge with approved adjustments is not voided");
    }
}
