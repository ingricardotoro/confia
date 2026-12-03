package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/**
 * The tax or the category of the concept changed after the manual charge was requested: it is not approved for terms it was not requested for. Published to clients as the Problem Details code {@code manual-charge-terms-changed}.
 */
public final class ManualChargeTermsChangedException extends DomainException {

    public static final String CODE = "manual-charge-terms-changed";

    public ManualChargeTermsChangedException() {
        super(CODE, "the terms of the manual charge changed after it was requested");
    }
}
