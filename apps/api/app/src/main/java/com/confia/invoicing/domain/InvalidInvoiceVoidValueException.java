package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * A value of a void request query that is not one of the values the contract names (for instance a status that is not one of the four).
 * The edge validates the same values first, so this is the second line of defense. Published to clients as the Problem Details code {@code validation-failed}.
 */
public final class InvalidInvoiceVoidValueException extends DomainException {

    public static final String CODE = "validation-failed";

    public InvalidInvoiceVoidValueException() {
        super(CODE, "the void request value is not one the contract names");
    }
}
