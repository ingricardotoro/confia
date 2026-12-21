package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The numbers of the range overlap those of another range of the same institution, establishment, emission point and document type, whatever its status (an assumption of the slice, pending validation with the accountant). Published to clients as the Problem Details code {@code cai-range-overlap}.
 */
public final class CaiRangeOverlapException extends DomainException {

    public static final String CODE = "cai-range-overlap";

    public CaiRangeOverlapException() {
        super(CODE, "the range overlaps another CAI range of the same combination");
    }
}
