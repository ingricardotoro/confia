package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The person who issued the invoice cannot approve or reject its void (segregation of duties, docs/03-seguridad.md, section 5.3). Published to clients as the Problem Details code {@code invoice-void-issuer-cannot-decide}.
 */
public final class InvoiceVoidIssuerDecidesException extends DomainException {

    public static final String CODE = "invoice-void-issuer-cannot-decide";

    public InvoiceVoidIssuerDecidesException() {
        super(CODE, "the one who issued the invoice does not decide its void");
    }
}
