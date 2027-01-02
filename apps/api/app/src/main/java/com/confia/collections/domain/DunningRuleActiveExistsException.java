package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * Another rule of the institution became active first: at most one is active, and the database says so with a partial unique index, so two concurrent activations cannot both win. Published to clients as the Problem Details code {@code dunning-rule-active-exists}.
 */
public final class DunningRuleActiveExistsException extends DomainException {

    public static final String CODE = "dunning-rule-active-exists";

    public DunningRuleActiveExistsException() {
        super(CODE, "another late-fee rule of the institution is already active");
    }
}
