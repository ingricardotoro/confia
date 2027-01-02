package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * The start of the rule is a day before today in Honduras, so activating it would change the past: register a new rule with a start of today or later. Published to clients as the Problem Details code {@code dunning-rule-start-passed}.
 */
public final class DunningRuleStartPassedException extends DomainException {

    public static final String CODE = "dunning-rule-start-passed";

    public DunningRuleStartPassedException() {
        super(CODE, "the late-fee rule start is before today in Honduras");
    }
}
