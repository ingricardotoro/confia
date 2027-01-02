package com.confia.collections.domain;

import com.confia.kernel.DomainException;

/**
 * The person who registered a rule cannot activate it: the activation is the second pair of eyes (docs/03-seguridad.md, section 5.3). It reuses the code of the other approvals of the system. Published to clients as the Problem Details code {@code self-approval-forbidden}.
 */
public final class DunningRuleSelfActivationException extends DomainException {

    public static final String CODE = "self-approval-forbidden";

    public DunningRuleSelfActivationException() {
        super(CODE, "the registrant cannot activate their own late-fee rule");
    }
}
