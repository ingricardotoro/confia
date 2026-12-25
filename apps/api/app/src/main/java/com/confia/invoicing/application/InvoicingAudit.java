package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditJson;
import com.confia.shared.security.AuthenticatedActor;
import java.util.UUID;

/**
 * The entries of the CAI ranges: {@code invoicing.cai-range.registered}, {@code invoicing.cai-range.activated} and {@code
 * invoicing.cai-range.suspended}, with the state before and after on the last two. They are built with {@link AuditJson}
 * and never by concatenation, and carry only what the SAR authorized (the CAI, codes, bounds, dates), identifiers of staff
 * accounts, statuses and, on a suspension, the reason that was typed: no personal datum of a student or a guardian exists
 * in this module. The activation names the activator as the approver and the registrant in the after state, so the trail
 * holds the two different people of the dual control.
 */
final class InvoicingAudit {

    static final String CAI_RANGE = "invoicing.cai_range";
    static final String REGISTERED = "invoicing.cai-range.registered";
    static final String ACTIVATED = "invoicing.cai-range.activated";
    static final String SUSPENDED = "invoicing.cai-range.suspended";
    static final String FISCAL_DOCUMENT = "invoicing.fiscal_document";
    static final String INVOICE_ISSUED = "invoicing.invoice.issued";
    static final String CREDIT_NOTE_ISSUED = "invoicing.credit-note.issued";
    static final String INVOICE_VOID_REQUESTED = "invoicing.invoice-void.requested";
    static final String INVOICE_VOID_APPROVED = "invoicing.invoice-void.approved";
    static final String INVOICE_VOID_REJECTED = "invoicing.invoice-void.rejected";

    private static final String ACTOR_KIND_STAFF = "staff";
    private static final String OUTCOME_SUCCESS = "success";

    private InvoicingAudit() {
    }

    /** The identifier of the request for the entry; a blank one gets a fresh identifier. */
    static UUID requestId(String requestId) {
        return requestId.isBlank() ? UUID.randomUUID() : UUID.fromString(requestId);
    }

    static AuditEntry registered(AuthenticatedActor actor, UUID requestId, CaiRange range) {
        return entry(actor, requestId, REGISTERED, range.id(), null, registeredJson(range), null, null);
    }

    static AuditEntry activated(AuthenticatedActor actor, UUID requestId, CaiRange before, CaiRange after) {
        String afterJson = AuditJson.object().text("status", after.status().code())
                .text("registeredBy", after.registeredBy().toString())
                .text("activatedBy", after.activatedBy().toString()).number("version", after.version()).toJson();
        return entry(actor, requestId, ACTIVATED, after.id(), statusJson(before), afterJson, null, after.activatedBy());
    }

    static AuditEntry suspended(AuthenticatedActor actor, UUID requestId, CaiRange before, CaiRange after) {
        String afterJson = AuditJson.object().text("status", after.status().code())
                .text("suspendedBy", after.suspendedBy().toString()).number("version", after.version()).toJson();
        return entry(actor, requestId, SUSPENDED, after.id(), statusJson(before), afterJson, after.suspensionReason(),
                null);
    }

    /**
     * The issuance of an invoice: the number, the range it came from, the payment, the totals and the hash of the content, with the
     * counter of the range before and after as the audit of the change of the current correlative. Neither the name nor the RTN of the
     * receiver reach the trail (only whether the document carries an RTN), nor any datum of the student.
     */
    static AuditEntry invoiceIssued(AuthenticatedActor actor, UUID requestId, InvoiceView invoice, long counterBefore) {
        String before = AuditJson.object().text("caiRangeId", invoice.caiRangeId().toString())
                .number("currentNumber", counterBefore).toJson();
        String after = AuditJson.object().text("number", invoice.number())
                .text("caiRangeId", invoice.caiRangeId().toString()).number("currentNumber", invoice.sequenceNumber())
                .text("paymentId", invoice.paymentId().toString()).text("currency", invoice.grandTotal().currency().name())
                .text("subtotal", invoice.subtotal().toPlainString())
                .text("discountTotal", invoice.discountTotal().toPlainString())
                .text("taxTotal", invoice.taxTotal().toPlainString())
                .text("grandTotal", invoice.grandTotal().toPlainString()).number("lineCount", invoice.lines().size())
                .bool("receiverHasRtn", invoice.receiverHasRtn()).text("contentHash", invoice.contentHash()).toJson();
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF, actor.accountId().toString(), null,
                null, requestId, null, INVOICE_ISSUED, FISCAL_DOCUMENT, invoice.id().toString(), OUTCOME_SUCCESS, before,
                after, null, null);
    }

    /**
     * The issuance of a credit note: its number, the range it came from, the invoice and the payment it corrects, the totals, the code of
     * the reason (never the free text a person may have typed, which can name someone), the hash of the content and the ledger
     * transaction and credit row it left, with the counter of the range before and after. Neither the name nor the RTN of the receiver
     * reach the trail, nor any datum of the student.
     */
    static AuditEntry creditNoteIssued(AuthenticatedActor actor, UUID requestId, CreditNoteView note, long counterBefore,
            UUID ledgerTransactionId, UUID creditPaymentId) {
        String before = AuditJson.object().text("caiRangeId", note.caiRangeId().toString())
                .number("currentNumber", counterBefore).toJson();
        String after = AuditJson.object().text("number", note.number()).text("caiRangeId", note.caiRangeId().toString())
                .number("currentNumber", note.sequenceNumber()).text("originalInvoiceId", note.originalInvoiceId().toString())
                .text("originalInvoiceNumber", note.originalInvoiceNumber()).text("paymentId", note.paymentId().toString())
                .text("reason", note.reason()).text("currency", note.grandTotal().currency().name())
                .text("subtotal", note.subtotal().toPlainString()).text("discountTotal", note.discountTotal().toPlainString())
                .text("taxTotal", note.taxTotal().toPlainString()).text("grandTotal", note.grandTotal().toPlainString())
                .number("lineCount", note.lines().size()).bool("receiverHasRtn", note.receiverHasRtn())
                .text("ledgerTransactionId", ledgerTransactionId.toString()).text("creditPaymentId", creditPaymentId.toString())
                .text("contentHash", note.contentHash()).toJson();
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF, actor.accountId().toString(), null,
                null, requestId, null, CREDIT_NOTE_ISSUED, FISCAL_DOCUMENT, note.id().toString(), OUTCOME_SUCCESS, before,
                after, note.reason(), null);
    }

    /**
     * The request to void an invoice: the request, the invoice and its number, who asked, when it expires, and the CODE of the reason
     * (never the free text a person typed, which can name someone). The invoice keeps its status.
     */
    static AuditEntry voidRequested(AuthenticatedActor actor, UUID requestId, InvoiceVoidRequestView request) {
        String before = AuditJson.object().text("status", "issued").toJson();
        String after = AuditJson.object().text("status", "issued").text("voidRequestId", request.id().toString())
                .text("invoiceNumber", request.invoiceNumber()).text("paymentId", request.paymentId().toString())
                .text("requestedBy", request.requestedBy().toString()).text("reason", request.reasonCode())
                .text("expiresAt", request.expiresAt().toString()).toJson();
        return voidEntry(actor, requestId, INVOICE_VOID_REQUESTED, request, before, after, null);
    }

    /**
     * The approval of a void: the invoice moves {@code issued} to {@code voided}, and the person who decided is recorded as the approver,
     * so the trail holds the two different people. Nothing is posted to the ledger. Only the code of the reason reaches the trail.
     */
    static AuditEntry voidApproved(AuthenticatedActor actor, UUID requestId, InvoiceVoidRequestView request) {
        String before = AuditJson.object().text("status", "issued").toJson();
        String after = AuditJson.object().text("status", "voided").text("voidRequestId", request.id().toString())
                .text("invoiceNumber", request.invoiceNumber()).text("paymentId", request.paymentId().toString())
                .text("requestedBy", request.requestedBy().toString())
                .text("decidedBy", request.decision().decidedBy().toString()).text("reason", request.reasonCode()).toJson();
        return voidEntry(actor, requestId, INVOICE_VOID_APPROVED, request, before, after, actor.accountId());
    }

    /** The rejection of a void: the invoice stays as it was. */
    static AuditEntry voidRejected(AuthenticatedActor actor, UUID requestId, InvoiceVoidRequestView request) {
        String before = AuditJson.object().text("status", "issued").toJson();
        String after = AuditJson.object().text("status", "issued").text("voidRequestId", request.id().toString())
                .text("invoiceNumber", request.invoiceNumber()).text("requestedBy", request.requestedBy().toString())
                .text("decidedBy", request.decision().decidedBy().toString()).text("reason", request.reasonCode()).toJson();
        return voidEntry(actor, requestId, INVOICE_VOID_REJECTED, request, before, after, actor.accountId());
    }

    private static AuditEntry voidEntry(AuthenticatedActor actor, UUID requestId, String action, InvoiceVoidRequestView request,
            String before, String after, UUID approverId) {
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF, actor.accountId().toString(), null,
                null, requestId, null, action, FISCAL_DOCUMENT, request.invoiceId().toString(), OUTCOME_SUCCESS, before, after,
                request.reasonCode(), approverId);
    }

    private static String statusJson(CaiRange range) {
        return AuditJson.object().text("status", range.status().code()).number("version", range.version()).toJson();
    }

    private static String registeredJson(CaiRange range) {
        return AuditJson.object().text("cai", range.cai()).text("documentType", range.documentType().code())
                .text("establishmentCode", range.establishmentCode())
                .text("emissionPointCode", range.emissionPointCode()).number("rangeFrom", range.rangeFrom())
                .number("rangeTo", range.rangeTo()).text("authorizedOn", range.authorizedOn().toString())
                .text("issuanceDeadline", range.issuanceDeadline().toString())
                .text("status", CaiRangeStatus.PENDING.code()).text("registeredBy", range.registeredBy().toString())
                .number("version", range.version()).toJson();
    }

    private static AuditEntry entry(AuthenticatedActor actor, UUID requestId, String action, UUID entityId,
            String before, String after, String reason, UUID approverId) {
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF,
                actor.accountId().toString(), null, null, requestId, null, action, CAI_RANGE, entityId.toString(),
                OUTCOME_SUCCESS, before, after, reason, approverId);
    }
}
