package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * The rule is not pending, so it can be neither activated nor discarded, or it is neither active nor pending, so it cannot be simulated. Published to clients as the Problem Details code {@code invalid-dunning-rule-state}.
 */
public final class InvalidDunningRuleStateException extends DomainException {

    public static final String CODE = "invalid-dunning-rule-state";

    public InvalidDunningRuleStateException() {
        super(CODE, "the late-fee rule status does not allow the operation");
    }
}
