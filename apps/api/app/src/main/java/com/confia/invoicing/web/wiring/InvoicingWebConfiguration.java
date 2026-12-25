package com.confia.invoicing.web.wiring;

import com.confia.invoicing.application.DecideInvoiceVoid;
import com.confia.invoicing.application.IssueCreditNote;
import com.confia.invoicing.application.IssueInvoice;
import com.confia.invoicing.application.ManageCaiRanges;
import com.confia.invoicing.application.RequestInvoiceVoid;
import com.confia.invoicing.application.ViewCreditNotes;
import com.confia.invoicing.application.ViewInvoiceVoidRequests;
import com.confia.invoicing.application.ViewInvoices;
import com.confia.invoicing.application.ViewSequenceContinuity;
import com.confia.invoicing.web.CaiRangeController;
import com.confia.invoicing.web.CreditNoteController;
import com.confia.invoicing.web.InvoiceController;
import com.confia.invoicing.web.InvoiceVoidController;
import com.confia.invoicing.web.SequenceContinuityController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of the web layer of {@code invoicing} for the administrative process (ADR-0024): it registers
 * the controllers of the CAI ranges and of the invoices and nothing else. The use case it takes comes from {@code InvoicingConfiguration}; the
 * controller is registered here and not there because a controller is a class of the {@code web} layer, and an {@code
 * infrastructure} package must not depend on it.
 *
 * <p>The portal and the worker never load it: the isolation tests of the process beans fail if a controller of this
 * module reaches either context.
 */
@Configuration(proxyBeanMethods = false)
public class InvoicingWebConfiguration {

    @Bean
    CaiRangeController caiRangeController(ManageCaiRanges caiRanges) {
        return new CaiRangeController(caiRanges);
    }

    @Bean
    CreditNoteController creditNoteController(IssueCreditNote issueCreditNote, ViewCreditNotes viewCreditNotes) {
        return new CreditNoteController(issueCreditNote, viewCreditNotes);
    }

    @Bean
    InvoiceVoidController invoiceVoidController(RequestInvoiceVoid requestInvoiceVoid, DecideInvoiceVoid decideInvoiceVoid,
            ViewInvoiceVoidRequests viewVoidRequests) {
        return new InvoiceVoidController(requestInvoiceVoid, decideInvoiceVoid, viewVoidRequests);
    }

    @Bean
    SequenceContinuityController sequenceContinuityController(ViewSequenceContinuity viewSequenceContinuity) {
        return new SequenceContinuityController(viewSequenceContinuity);
    }

    @Bean
    InvoiceController invoiceController(IssueInvoice issueInvoice, ViewInvoices viewInvoices) {
        return new InvoiceController(issueInvoice, viewInvoices);
    }
}
