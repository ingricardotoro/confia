package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The document was already voided: a voided document is never voided again nor corrected (docs/ui-ux/04-patrones-de-interaccion.md). Published to clients as the Problem Details code {@code fiscal-document-already-voided}.
 */
public final class FiscalDocumentAlreadyVoidedException extends DomainException {

    public static final String CODE = "fiscal-document-already-voided";

    public FiscalDocumentAlreadyVoidedException() {
        super(CODE, "the fiscal document was already voided");
    }
}
