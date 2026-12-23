package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The person who issued the invoice cannot issue its credit note (segregation of duties, docs/03-seguridad.md, section 5.3). Published to clients as the Problem Details code {@code credit-note-same-actor}.
 */
public final class CreditNoteSameActorException extends DomainException {

    public static final String CODE = "credit-note-same-actor";

    public CreditNoteSameActorException() {
        super(CODE, "the one who issued the invoice does not credit it");
    }
}
