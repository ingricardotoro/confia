package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The person who requested the void cannot approve or reject it (segregation of duties, docs/03-seguridad.md, section 5.3). Published to clients as the Problem Details code {@code invoice-void-requester-cannot-decide}.
 */
public final class InvoiceVoidRequesterDecidesException extends DomainException {

    public static final String CODE = "invoice-void-requester-cannot-decide";

    public InvoiceVoidRequesterDecidesException() {
        super(CODE, "the one who requested the void does not decide it");
    }
}
