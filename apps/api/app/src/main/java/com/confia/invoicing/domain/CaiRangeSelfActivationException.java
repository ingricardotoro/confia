package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The person who registered a range cannot activate it: the activation is the second pair of eyes (docs/03-seguridad.md, section 5.3). It reuses the code of the other approvals of the system, {@code self-approval-forbidden}, so the clients that already know it need nothing new. Published to clients as the Problem Details code {@code self-approval-forbidden}.
 */
public final class CaiRangeSelfActivationException extends DomainException {

    public static final String CODE = "self-approval-forbidden";

    public CaiRangeSelfActivationException() {
        super(CODE, "the registrant cannot activate their own CAI range");
    }
}
