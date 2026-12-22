package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The range cannot issue a document because it is not active (pending, suspended or expired): INV-27. Published to clients as the Problem Details code {@code cai-range-not-active}.
 */
public final class CaiRangeNotActiveException extends DomainException {

    public static final String CODE = "cai-range-not-active";

    public CaiRangeNotActiveException() {
        super(CODE, "the CAI range is not active");
    }
}
