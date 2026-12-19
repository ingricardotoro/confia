package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The combination of establishment, emission point and document type already has an active range: at most one is active, so the issuance never has to choose. Published to clients as the Problem Details code {@code cai-range-active-exists}.
 */
public final class CaiRangeActiveExistsException extends DomainException {

    public static final String CODE = "cai-range-active-exists";

    public CaiRangeActiveExistsException() {
        super(CODE, "another CAI range of the same combination is already active");
    }
}
