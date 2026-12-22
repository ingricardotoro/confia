package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * A value that breaks a rule of a fiscal document (an empty invoice, a malformed issuer or receiver, an amount that is not a positive multiple of the minor unit). The edge validates the same rules first, so this is the second line of defense. Published to clients as the Problem Details code {@code invalid-fiscal-document}.
 */
public final class InvalidFiscalDocumentException extends DomainException {

    public static final String CODE = "invalid-fiscal-document";

    public InvalidFiscalDocumentException() {
        super(CODE, "the fiscal document value breaks a domain rule");
    }
}
