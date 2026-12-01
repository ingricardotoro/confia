package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/**
 * The request for a manual charge was already approved or rejected, by this request or by another one. Published to clients as the Problem Details code {@code manual-charge-already-decided}.
 */
public final class ManualChargeAlreadyDecidedException extends DomainException {

    public static final String CODE = "manual-charge-already-decided";

    public ManualChargeAlreadyDecidedException() {
        super(CODE, "the manual charge request was already decided");
    }
}
