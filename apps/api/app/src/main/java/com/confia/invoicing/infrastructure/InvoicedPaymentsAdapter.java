package com.confia.invoicing.infrastructure;

import static confia.generated.jooq.tables.InvoicingFiscalDocument.INVOICING_FISCAL_DOCUMENT;

import com.confia.invoicing.domain.FiscalDocumentStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoicedPayments;
import java.util.UUID;
import org.jooq.DSLContext;

/**
 * The adapter of the port {@code payments} defines to ask whether a payment has an issued invoice: one existence query over {@code
 * invoicing_fiscal_document} that leaves out the voided invoices (a voided invoice frees its payment). It only reads, inside the transaction of the caller.
 */
public final class InvoicedPaymentsAdapter implements InvoicedPayments {

    private final DSLContext dsl;

    public InvoicedPaymentsAdapter(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public boolean hasInvoice(InstitutionId institutionId, UUID paymentId) {
        return dsl.fetchExists(INVOICING_FISCAL_DOCUMENT, INVOICING_FISCAL_DOCUMENT.INSTITUTION_ID.eq(institutionId.value())
                .and(INVOICING_FISCAL_DOCUMENT.PAYMENT_ID.eq(paymentId))
                .and(INVOICING_FISCAL_DOCUMENT.DOCUMENT_TYPE.eq(FiscalDocumentType.INVOICE.code()))
                // A voided invoice freed its payment: it no longer stops a new invoice or the reversal of the payment.
                .and(INVOICING_FISCAL_DOCUMENT.STATUS.ne(FiscalDocumentStatus.VOIDED.code())));
    }
}
