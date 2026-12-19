package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The range cannot be activated because its issuance deadline passed, as of today in Honduras. Published to clients as the Problem Details code {@code cai-range-expired}.
 */
public final class CaiRangeExpiredException extends DomainException {

    public static final String CODE = "cai-range-expired";

    public CaiRangeExpiredException() {
        super(CODE, "the issuance deadline of the CAI range has passed");
    }
}
