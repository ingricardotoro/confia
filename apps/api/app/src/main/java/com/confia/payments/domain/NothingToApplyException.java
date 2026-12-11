package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The student has no credit balance to apply or no open charge to receive it, so the request would write nothing. Published to
 * clients as the Problem Details code {@code nothing-to-apply}.
 */
public final class NothingToApplyException extends DomainException {

    public static final String CODE = "nothing-to-apply";

    public NothingToApplyException() {
        super(CODE, "the student has no credit balance to apply to an open charge");
    }
}
