package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * A value that breaks a rule of a CAI range (a malformed CAI or code, bounds or dates out of order, a blank reason). The edge validates the same rules first, so this is the second line of defense. Published to clients as the Problem Details code {@code validation-failed}.
 */
public final class InvalidCaiRangeValueException extends DomainException {

    public static final String CODE = "validation-failed";

    public InvalidCaiRangeValueException() {
        super(CODE, "the CAI range value breaks a domain rule");
    }
}
