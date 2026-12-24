package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The day of the issuance has passed in Honduras (America/Tegucigalpa): the correction is a credit note. PENDING VALIDATION WITH THE ACCOUNTANT (risk R02). Published to clients as the Problem Details code {@code invoice-void-window-closed}.
 */
public final class InvoiceVoidWindowClosedException extends DomainException {

    public static final String CODE = "invoice-void-window-closed";

    public InvoiceVoidWindowClosedException() {
        super(CODE, "an invoice is voided only on the calendar day of Honduras it was issued");
    }
}
