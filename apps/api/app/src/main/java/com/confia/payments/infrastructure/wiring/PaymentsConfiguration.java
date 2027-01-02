package com.confia.payments.infrastructure.wiring;

import com.confia.cashbox.application.api.CashPaymentReversals;
import com.confia.cashbox.application.api.CashPayments;
import com.confia.cashbox.application.api.CashRefunds;
import com.confia.charges.application.api.ChargePayments;
import com.confia.charges.application.api.PayableCharges;
import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.identity.application.directory.OwnRecordPolicy;
import com.confia.ledger.application.api.LedgerAccountDirectory;
import com.confia.ledger.application.api.LedgerAccountUsage;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.application.ApplyStudentCredit;
import com.confia.payments.application.InvoiceablePaymentsService;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.payments.application.api.InvoicedPayments;
import com.confia.payments.application.api.OutstandingCharges;
import com.confia.payments.application.CreditNoteCreditService;
import com.confia.payments.application.api.CreditNoteCredits;
import com.confia.payments.application.ConfirmPayment;
import com.confia.payments.application.CreditApplicationRepository;
import com.confia.payments.application.CreditRefundRepository;
import com.confia.payments.application.CreditTransferRepository;
import com.confia.payments.application.DecideCreditRefund;
import com.confia.payments.application.DecideCreditTransfer;
import com.confia.payments.application.DecidePaymentReversal;
import com.confia.payments.application.DeliverCreditRefund;
import com.confia.payments.application.GetPayment;
import com.confia.payments.application.ListCreditApplications;
import com.confia.payments.application.ListPayments;
import com.confia.payments.application.ManagePostingAccounts;
import com.confia.payments.application.PaymentAllocationRepository;
import com.confia.payments.application.PaymentDecisionRepository;
import com.confia.payments.application.PaymentRepository;
import com.confia.payments.application.PaymentReversalRepository;
import com.confia.payments.application.PaymentScope;
import com.confia.payments.application.PostingAccountRepository;
import com.confia.payments.application.RegisterPayment;
import com.confia.payments.application.RejectPayment;
import com.confia.payments.application.RequestCreditRefund;
import com.confia.payments.application.RequestCreditTransfer;
import com.confia.payments.application.RequestPaymentReversal;
import com.confia.payments.application.ViewCreditRefunds;
import com.confia.payments.application.ViewCreditSiblings;
import com.confia.payments.application.ViewCreditTransfers;
import com.confia.payments.application.ViewPaymentReversals;
import com.confia.payments.application.StudentOutstandingCharges;
import com.confia.payments.application.ViewStudentCredit;
import com.confia.payments.infrastructure.AllocationChargePayments;
import com.confia.payments.infrastructure.JooqCreditApplicationRepository;
import com.confia.payments.infrastructure.JooqCreditRefundRepository;
import com.confia.payments.infrastructure.JooqCreditTransferRepository;
import com.confia.payments.infrastructure.JooqPaymentAllocationRepository;
import com.confia.payments.infrastructure.JooqPaymentDecisionRepository;
import com.confia.payments.infrastructure.JooqPaymentRepository;
import com.confia.payments.infrastructure.JooqPaymentReversalRepository;
import com.confia.payments.infrastructure.JooqPostingAccountRepository;
import com.confia.payments.infrastructure.PostingAccountUsage;
import com.confia.payments.infrastructure.RoleDirectoryPaymentScope;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of {@code payments} for the administrative process (docs/cortes/payments-register.md; ADR-0024): the
 * jOOQ adapters of the payments, their decisions, their allocations and the map of posting accounts, the use cases over them, and
 * the two ports that other modules consume ({@code ChargePayments}, which tells {@code charges} what has been paid, and {@code
 * LedgerAccountUsage}, which tells the ledger which accounts the map points at). The controllers are registered by {@code
 * PaymentsWebConfiguration}. It needs a {@link DSLContext}, the transactional component, the audit writer and a clock, which only
 * the administrative process has, and the public APIs that {@code ledger}, {@code charges}, {@code cashbox}, {@code students}
 * and {@code identity} publish. The portal and the worker never load it.
 */
@Configuration(proxyBeanMethods = false)
public class PaymentsConfiguration {

    @Bean
    PaymentRepository paymentRepository(DSLContext dsl) {
        return new JooqPaymentRepository(dsl);
    }

    @Bean
    PaymentDecisionRepository paymentDecisionRepository(DSLContext dsl) {
        return new JooqPaymentDecisionRepository(dsl);
    }

    @Bean
    PaymentAllocationRepository paymentAllocationRepository(DSLContext dsl) {
        return new JooqPaymentAllocationRepository(dsl);
    }

    @Bean
    PaymentReversalRepository paymentReversalRepository(DSLContext dsl) {
        return new JooqPaymentReversalRepository(dsl);
    }

    @Bean
    CreditApplicationRepository creditApplicationRepository(DSLContext dsl) {
        return new JooqCreditApplicationRepository(dsl);
    }

    @Bean
    CreditTransferRepository creditTransferRepository(DSLContext dsl) {
        return new JooqCreditTransferRepository(dsl);
    }

    @Bean
    CreditRefundRepository creditRefundRepository(DSLContext dsl) {
        return new JooqCreditRefundRepository(dsl);
    }

    @Bean
    PostingAccountRepository paymentsPostingAccountRepository(DSLContext dsl) {
        return new JooqPostingAccountRepository(dsl);
    }

    @Bean
    PaymentScope paymentScope(OwnRecordPolicy scopes) {
        return new RoleDirectoryPaymentScope(scopes);
    }

    /** What has been paid on a charge: charges asks it to show the outstanding amount and to refuse the void of a paid one. */
    @Bean
    ChargePayments chargePayments(PaymentAllocationRepository allocations) {
        return new AllocationChargePayments(allocations);
    }

    /** What the active charges of a student stand at, which {@code collections} reads to simulate the late fee. */
    @Bean
    OutstandingCharges outstandingCharges(PayableCharges charges, PaymentAllocationRepository allocations) {
        return new StudentOutstandingCharges(charges, allocations);
    }

    /** Tells the ledger which accounts the payments map points at, so it refuses to deactivate one of them. */
    @Bean
    LedgerAccountUsage paymentsPostingAccountUsage(DSLContext dsl) {
        return new PostingAccountUsage(dsl);
    }

    @Bean
    RegisterPayment registerPayment(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentDecisionRepository decisions, PaymentAllocationRepository allocations,
            PostingAccountRepository postingAccounts, StudentDirectory students, CashPayments cash,
            LedgerPostingApi ledger, LedgerAccountDirectory ledgerAccounts, PayableCharges charges,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new RegisterPayment(transactionRunner, payments, decisions, allocations, postingAccounts, students, cash,
                ledger, ledgerAccounts, charges, auditLogWriter, clock);
    }

    @Bean
    ConfirmPayment confirmPayment(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentDecisionRepository decisions, PaymentAllocationRepository allocations,
            PostingAccountRepository postingAccounts, StudentDirectory students, LedgerPostingApi ledger,
            LedgerAccountDirectory ledgerAccounts, PayableCharges charges, PaymentScope scope, AuditLogWriter auditLogWriter, Clock clock) {
        return new ConfirmPayment(transactionRunner, payments, decisions, allocations, postingAccounts, students, ledger,
                ledgerAccounts, charges, scope, auditLogWriter, clock);
    }

    @Bean
    RejectPayment rejectPayment(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentDecisionRepository decisions, PaymentAllocationRepository allocations, StudentDirectory students,
            PayableCharges charges, PaymentScope scope, AuditLogWriter auditLogWriter, Clock clock) {
        return new RejectPayment(transactionRunner, payments, decisions, allocations, students, charges, scope, auditLogWriter,
                clock);
    }

    @Bean
    ListPayments listPayments(TransactionRunner transactionRunner, PaymentRepository payments, StudentDirectory students,
            PaymentScope scope) {
        return new ListPayments(transactionRunner, payments, students, scope);
    }

    @Bean
    GetPayment getPayment(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentDecisionRepository decisions, PaymentAllocationRepository allocations, StudentDirectory students,
            PayableCharges charges, PaymentScope scope,
            PaymentReversalRepository reversals, Clock clock) {
        return new GetPayment(transactionRunner, payments, decisions, allocations, students, charges, scope, reversals, clock);
    }

    @Bean
    RequestPaymentReversal requestPaymentReversal(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentReversalRepository reversals, CreditTransferRepository transfers, CreditRefundRepository refunds,
            StudentDirectory students, CashPaymentReversals cash, InvoicedPayments invoiced, PaymentScope scope,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new RequestPaymentReversal(transactionRunner, payments, reversals, transfers, refunds, students, cash, invoiced,
                scope, auditLogWriter, clock);
    }

    /** What {@code invoicing} reads of a payment: the facts and the allocations, with the lock of the row. */
    @Bean
    InvoiceablePayments invoiceablePayments(PaymentRepository payments, PaymentAllocationRepository allocations,
            PaymentScope scope) {
        return new InvoiceablePaymentsService(payments, allocations, scope);
    }

    /** What {@code invoicing} calls to leave the student the credit of a credit note (docs/cortes/invoicing-credit-notes.md). */
    @Bean
    CreditNoteCredits creditNoteCredits(TransactionRunner transactionRunner, PaymentRepository payments, Clock clock) {
        return new CreditNoteCreditService(transactionRunner, payments, clock);
    }

    @Bean
    DecidePaymentReversal decidePaymentReversal(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentDecisionRepository decisions, PaymentReversalRepository reversals, CreditTransferRepository transfers,
            CreditRefundRepository refunds, StudentDirectory students, CashPaymentReversals cash, InvoicedPayments invoiced,
            LedgerPostingApi ledger, PaymentScope scope, AuditLogWriter auditLogWriter, Clock clock) {
        return new DecidePaymentReversal(transactionRunner, payments, decisions, reversals, transfers, refunds, students, cash,
                invoiced, ledger, scope, auditLogWriter, clock);
    }

    @Bean
    ViewPaymentReversals viewPaymentReversals(TransactionRunner transactionRunner, PaymentReversalRepository reversals,
            PaymentRepository payments, StudentDirectory students, PaymentScope scope, Clock clock) {
        return new ViewPaymentReversals(transactionRunner, reversals, payments, students, scope, clock);
    }

    @Bean
    ViewStudentCredit viewStudentCredit(TransactionRunner transactionRunner, StudentDirectory students,
            CreditApplicationRepository applications, PaymentAllocationRepository allocations, PayableCharges charges) {
        return new ViewStudentCredit(transactionRunner, students, applications, allocations, charges);
    }

    @Bean
    ApplyStudentCredit applyStudentCredit(TransactionRunner transactionRunner, StudentDirectory students,
            CreditApplicationRepository applications, PaymentAllocationRepository allocations, PayableCharges charges,
            LedgerPostingApi ledger, AuditLogWriter auditLogWriter, Clock clock) {
        return new ApplyStudentCredit(transactionRunner, students, applications, allocations, charges, ledger,
                auditLogWriter, clock);
    }

    @Bean
    ListCreditApplications listCreditApplications(TransactionRunner transactionRunner, StudentDirectory students,
            CreditApplicationRepository applications, PayableCharges charges) {
        return new ListCreditApplications(transactionRunner, students, applications, charges);
    }

    @Bean
    ViewCreditSiblings viewCreditSiblings(TransactionRunner transactionRunner, StudentDirectory students, StudentSiblings siblings,
            PaymentAllocationRepository allocations, PayableCharges charges) {
        return new ViewCreditSiblings(transactionRunner, students, siblings, allocations, charges);
    }

    @Bean
    RequestCreditTransfer requestCreditTransfer(TransactionRunner transactionRunner, StudentDirectory students,
            StudentSiblings siblings, CreditTransferRepository transfers, CreditApplicationRepository sources,
            PaymentAllocationRepository allocations, PayableCharges charges, AuditLogWriter auditLogWriter, Clock clock) {
        return new RequestCreditTransfer(transactionRunner, students, siblings, transfers, sources, allocations, charges,
                auditLogWriter, clock);
    }

    @Bean
    DecideCreditTransfer decideCreditTransfer(TransactionRunner transactionRunner, StudentDirectory students,
            StudentSiblings siblings, CreditTransferRepository transfers, CreditApplicationRepository sources,
            PaymentAllocationRepository allocations, PayableCharges charges, LedgerPostingApi ledger,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new DecideCreditTransfer(transactionRunner, students, siblings, transfers, sources, allocations, charges, ledger,
                auditLogWriter, clock);
    }

    @Bean
    ViewCreditTransfers viewCreditTransfers(TransactionRunner transactionRunner, CreditTransferRepository transfers,
            StudentDirectory students, PayableCharges charges, Clock clock) {
        return new ViewCreditTransfers(transactionRunner, transfers, students, charges, clock);
    }

    @Bean
    RequestCreditRefund requestCreditRefund(TransactionRunner transactionRunner, StudentDirectory students,
            StudentSiblings guardianLinks, CreditRefundRepository refunds, CreditApplicationRepository sources,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new RequestCreditRefund(transactionRunner, students, guardianLinks, refunds, sources, auditLogWriter, clock);
    }

    @Bean
    DecideCreditRefund decideCreditRefund(TransactionRunner transactionRunner, StudentDirectory students,
            StudentSiblings guardianLinks, CreditRefundRepository refunds, CreditApplicationRepository sources,
            LedgerPostingApi ledger, AuditLogWriter auditLogWriter, Clock clock) {
        return new DecideCreditRefund(transactionRunner, students, guardianLinks, refunds, sources, ledger, auditLogWriter,
                clock);
    }

    @Bean
    DeliverCreditRefund deliverCreditRefund(TransactionRunner transactionRunner, StudentDirectory students,
            CreditRefundRepository refunds, PostingAccountRepository postingAccounts, PaymentAllocationRepository allocations,
            PayableCharges charges, LedgerAccountDirectory ledgerAccounts, LedgerPostingApi ledger, CashRefunds cash,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new DeliverCreditRefund(transactionRunner, students, refunds, postingAccounts, allocations, charges,
                ledgerAccounts, ledger, cash, auditLogWriter, clock);
    }

    @Bean
    ViewCreditRefunds viewCreditRefunds(TransactionRunner transactionRunner, CreditRefundRepository refunds,
            StudentDirectory students, Clock clock) {
        return new ViewCreditRefunds(transactionRunner, refunds, students, clock);
    }

    /** The map of the cash and bank accounts, read and set through the routes of the payments map. */
    @Bean
    ManagePostingAccounts managePaymentsPostingAccounts(TransactionRunner transactionRunner,
            PostingAccountRepository postingAccounts, LedgerAccountDirectory ledgerAccounts,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new ManagePostingAccounts(transactionRunner, postingAccounts, ledgerAccounts, auditLogWriter, clock);
    }
}
