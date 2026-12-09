package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/** A request for the reversal of a payment was not decided within 72 hours: it is expired. Published to clients as the Problem Details code {@code approval-expired}. */
public final class ApprovalExpiredException extends DomainException {

    public static final String CODE = "approval-expired";

    public ApprovalExpiredException() {
        super(CODE, "the payment reversal request expired after 72 hours");
    }
}
