package com.confia.invoicing.infrastructure.wiring;

import com.confia.charges.application.api.ChargeFiscalSnapshots;
import com.confia.guardians.application.billing.GuardianBillingDirectory;
import com.confia.invoicing.application.CaiRangeRepository;
import com.confia.invoicing.application.ContentHasher;
import com.confia.invoicing.application.FiscalDocumentRepository;
import com.confia.invoicing.application.DecideInvoiceVoid;
import com.confia.invoicing.application.InvoiceVoidRepository;
import com.confia.invoicing.application.IssueCreditNote;
import com.confia.invoicing.application.IssueInvoice;
import com.confia.invoicing.application.ManageCaiRanges;
import com.confia.invoicing.application.ReceiverRtnProtector;
import com.confia.invoicing.application.ReceiverRtnReader;
import com.confia.invoicing.application.RequestInvoiceVoid;
import com.confia.invoicing.application.ViewCreditNotes;
import com.confia.invoicing.application.ViewInvoiceVoidRequests;
import com.confia.invoicing.application.ViewInvoices;
import com.confia.invoicing.application.SequenceContinuityRepository;
import com.confia.invoicing.application.ViewSequenceContinuity;
import com.confia.invoicing.domain.AlertThresholds;
import com.confia.invoicing.infrastructure.ColumnEncryptionReceiverRtnProtector;
import com.confia.invoicing.infrastructure.InvoicedPaymentsAdapter;
import com.confia.invoicing.infrastructure.JooqCaiRangeRepository;
import com.confia.invoicing.infrastructure.JooqFiscalDocumentRepository;
import com.confia.invoicing.infrastructure.JooqInvoiceVoidRepository;
import com.confia.invoicing.infrastructure.JooqSequenceContinuityRepository;
import com.confia.invoicing.infrastructure.Sha256ContentHasher;
import com.confia.ledger.application.api.LedgerAccountDirectory;
import com.confia.ledger.application.api.LedgerIntegrityApi;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.organization.application.directory.InstitutionIdentityDirectory;
import com.confia.payments.application.api.CreditNoteCredits;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.payments.application.api.InvoicedPayments;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.crypto.ColumnEncryptionService;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of {@code invoicing} for the administrative process (docs/cortes/invoicing-cai-ranges.md;
 * ADR-0024): the jOOQ adapter of the CAI ranges and the use case over it. The controller is registered by {@code
 * InvoicingWebConfiguration}. It needs a {@link DSLContext}, the transactional component, the audit writer and a clock,
 * which only the administrative process has.
 */
@Configuration(proxyBeanMethods = false)
public class InvoicingConfiguration {

    @Bean
    CaiRangeRepository caiRangeRepository(DSLContext dsl) {
        return new JooqCaiRangeRepository(dsl);
    }

    /**
     * The alert thresholds are the provisional ones of docs/04, section 5 (PENDING VALIDATION WITH THE ACCOUNTANT); the
     * day an institution can configure its own, this bean is the one place that reads them.
     */
    @Bean
    ManageCaiRanges manageCaiRanges(TransactionRunner transactionRunner, CaiRangeRepository ranges,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new ManageCaiRanges(transactionRunner, ranges, auditLogWriter, clock, AlertThresholds.provisional());
    }

    @Bean
    FiscalDocumentRepository fiscalDocumentRepository(DSLContext dsl) {
        return new JooqFiscalDocumentRepository(dsl);
    }

    @Bean
    ContentHasher contentHasher() {
        return new Sha256ContentHasher();
    }

    /** One adapter, two ports: it protects the RTN of a new document and reads back the one of an invoice, for a credit note. */
    @Bean
    ColumnEncryptionReceiverRtnProtector receiverRtnProtector(ColumnEncryptionService encryption) {
        return new ColumnEncryptionReceiverRtnProtector(encryption);
    }

    /**
     * The issuance of the invoice of a confirmed payment (docs/cortes/invoicing-invoice-issuance.md): it reads the payment, the
     * charges, the receiver and the issuer through the public API of the modules that own them.
     */
    @Bean
    IssueInvoice issueInvoice(TransactionRunner transactionRunner, CaiRangeRepository ranges,
            FiscalDocumentRepository documents, InvoiceablePayments payments, ChargeFiscalSnapshots charges,
            GuardianBillingDirectory guardians, InstitutionIdentityDirectory institutions, ReceiverRtnProtector rtnProtector,
            ContentHasher hasher, AuditLogWriter auditLogWriter, Clock clock) {
        return new IssueInvoice(transactionRunner, ranges, documents, payments, charges, guardians, institutions,
                rtnProtector, hasher, auditLogWriter, clock);
    }

    /**
     * The issuance of the credit note of an invoice (docs/cortes/invoicing-credit-notes.md): it reads the payment, the postings of the
     * charges and the accounts of the chart, posts the CREDIT_NOTE transaction and leaves the student the credit, through the public API
     * of the modules that own them.
     */
    @Bean
    IssueCreditNote issueCreditNote(TransactionRunner transactionRunner, CaiRangeRepository ranges,
            FiscalDocumentRepository documents, InvoiceablePayments payments, LedgerPostingApi ledger,
            LedgerIntegrityApi ledgerReads, LedgerAccountDirectory ledgerAccounts, CreditNoteCredits credits,
            InstitutionIdentityDirectory institutions, ReceiverRtnProtector rtnProtector, ReceiverRtnReader rtnReader,
            ContentHasher hasher, AuditLogWriter auditLogWriter, Clock clock) {
        return new IssueCreditNote(transactionRunner, ranges, documents, payments, ledger, ledgerReads, ledgerAccounts, credits,
                institutions, rtnProtector, rtnReader, hasher, auditLogWriter, clock);
    }

    @Bean
    ViewCreditNotes viewCreditNotes(TransactionRunner transactionRunner, FiscalDocumentRepository documents,
            InvoiceablePayments payments) {
        return new ViewCreditNotes(transactionRunner, documents, payments);
    }

    @Bean
    ViewInvoices viewInvoices(TransactionRunner transactionRunner, FiscalDocumentRepository documents,
            InvoiceablePayments payments, InvoiceVoidRepository voids) {
        return new ViewInvoices(transactionRunner, documents, payments, voids);
    }

    @Bean
    InvoiceVoidRepository invoiceVoidRepository(DSLContext dsl) {
        return new JooqInvoiceVoidRepository(dsl);
    }

    /**
     * The void of an invoice in two steps (docs/cortes/invoicing-invoice-voids.md): a request with a reason, and the decision of another
     * person. The time of both is the clock of the database, so they take no {@link Clock}. Voiding posts nothing to the ledger.
     */
    @Bean
    RequestInvoiceVoid requestInvoiceVoid(TransactionRunner transactionRunner, InvoiceVoidRepository voids,
            InvoiceablePayments payments, AuditLogWriter auditLogWriter) {
        return new RequestInvoiceVoid(transactionRunner, voids, payments, auditLogWriter);
    }

    @Bean
    DecideInvoiceVoid decideInvoiceVoid(TransactionRunner transactionRunner, InvoiceVoidRepository voids,
            FiscalDocumentRepository documents, InvoiceablePayments payments, AuditLogWriter auditLogWriter) {
        return new DecideInvoiceVoid(transactionRunner, voids, documents, payments, auditLogWriter);
    }

    @Bean
    ViewInvoiceVoidRequests viewInvoiceVoidRequests(TransactionRunner transactionRunner, InvoiceVoidRepository voids,
            InvoiceablePayments payments) {
        return new ViewInvoiceVoidRequests(transactionRunner, voids, payments);
    }

    @Bean
    SequenceContinuityRepository sequenceContinuityRepository(DSLContext dsl) {
        return new JooqSequenceContinuityRepository(dsl);
    }

    /** The fiscal sequence continuity report (docs/cortes/invoicing-sequence-continuity.md): it only reads, in read-only transactions. */
    @Bean
    ViewSequenceContinuity viewSequenceContinuity(TransactionRunner transactionRunner, SequenceContinuityRepository continuity,
            Clock clock) {
        return new ViewSequenceContinuity(transactionRunner, continuity, clock);
    }

    /** The answer {@code payments} asks for before it reverses a payment: whether it has an issued invoice. */
    @Bean
    InvoicedPayments invoicedPayments(DSLContext dsl) {
        return new InvoicedPaymentsAdapter(dsl);
    }
}
