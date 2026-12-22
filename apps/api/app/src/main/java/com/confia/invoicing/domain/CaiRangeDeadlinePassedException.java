package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * Today in Honduras is after the issuance deadline of the range, so it cannot issue (the deadline day itself is valid): INV-27. Published to clients as the Problem Details code {@code cai-range-deadline-passed}.
 */
public final class CaiRangeDeadlinePassedException extends DomainException {

    public static final String CODE = "cai-range-deadline-passed";

    public CaiRangeDeadlinePassedException() {
        super(CODE, "the issuance deadline of the CAI range has passed");
    }
}
