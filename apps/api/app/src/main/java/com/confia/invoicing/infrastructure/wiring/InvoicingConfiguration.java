package com.confia.invoicing.infrastructure.wiring;

import com.confia.charges.application.api.ChargeFiscalSnapshots;
import com.confia.guardians.application.billing.GuardianBillingDirectory;
import com.confia.invoicing.application.CaiRangeRepository;
import com.confia.invoicing.application.ContentHasher;
import com.confia.invoicing.application.FiscalDocumentRepository;
import com.confia.invoicing.application.IssueInvoice;
import com.confia.invoicing.application.ManageCaiRanges;
import com.confia.invoicing.application.ReceiverRtnProtector;
import com.confia.invoicing.application.ViewInvoices;
import com.confia.invoicing.domain.AlertThresholds;
import com.confia.invoicing.infrastructure.ColumnEncryptionReceiverRtnProtector;
import com.confia.invoicing.infrastructure.InvoicedPaymentsAdapter;
import com.confia.invoicing.infrastructure.JooqCaiRangeRepository;
import com.confia.invoicing.infrastructure.JooqFiscalDocumentRepository;
import com.confia.invoicing.infrastructure.Sha256ContentHasher;
import com.confia.organization.application.directory.InstitutionIdentityDirectory;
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

    @Bean
    ReceiverRtnProtector receiverRtnProtector(ColumnEncryptionService encryption) {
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

    @Bean
    ViewInvoices viewInvoices(TransactionRunner transactionRunner, FiscalDocumentRepository documents,
            InvoiceablePayments payments) {
        return new ViewInvoices(transactionRunner, documents, payments);
    }

    /** The answer {@code payments} asks for before it reverses a payment: whether it has an issued invoice. */
    @Bean
    InvoicedPayments invoicedPayments(DSLContext dsl) {
        return new InvoicedPaymentsAdapter(dsl);
    }
}
