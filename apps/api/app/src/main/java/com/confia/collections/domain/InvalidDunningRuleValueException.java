package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * A value that breaks a rule of a late-fee rule (a negative grace period, a percentage out of range, an amount that is not whole cents, a start in the past). The edge validates the same rules first, so this is the second line of defense. Published to clients as the Problem Details code {@code validation-failed}.
 */
public final class InvalidDunningRuleValueException extends DomainException {

    public static final String CODE = "validation-failed";

    public InvalidDunningRuleValueException() {
        super(CODE, "the late-fee rule value breaks a domain rule");
    }
}
