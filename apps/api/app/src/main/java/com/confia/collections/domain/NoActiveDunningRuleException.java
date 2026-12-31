package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * The institution has no active rule, so there is nothing to simulate against: activate one, or name a pending rule. Published to clients as the Problem Details code {@code no-active-dunning-rule}.
 */
public final class NoActiveDunningRuleException extends DomainException {

    public static final String CODE = "no-active-dunning-rule";

    public NoActiveDunningRuleException() {
        super(CODE, "the institution has no active late-fee rule");
    }
}
