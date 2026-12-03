package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/**
 * A request for a manual charge was not decided within 72 hours: it is expired and can no longer be approved or rejected. Published to clients as the Problem Details code {@code approval-expired}.
 */
public final class ApprovalExpiredException extends DomainException {

    public static final String CODE = "approval-expired";

    public ApprovalExpiredException() {
        super(CODE, "the manual charge request expired after 72 hours");
    }
}
