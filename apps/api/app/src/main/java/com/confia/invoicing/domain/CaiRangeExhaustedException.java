package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The next correlative would pass the upper bound of the authorized range: INV-27. Published to clients as the Problem Details code {@code cai-range-exhausted}.
 */
public final class CaiRangeExhaustedException extends DomainException {

    public static final String CODE = "cai-range-exhausted";

    public CaiRangeExhaustedException() {
        super(CODE, "the CAI range has no numbers left");
    }
}
