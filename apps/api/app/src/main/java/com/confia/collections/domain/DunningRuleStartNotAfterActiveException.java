package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * The rule to activate does not start after the one in force, so the earlier rule could not be closed the day before. Published to clients as the Problem Details code {@code dunning-rule-start-not-after-active}.
 */
public final class DunningRuleStartNotAfterActiveException extends DomainException {

    public static final String CODE = "dunning-rule-start-not-after-active";

    public DunningRuleStartNotAfterActiveException() {
        super(CODE, "the late-fee rule starts on or before the start of the active one");
    }
}
