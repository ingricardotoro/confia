package com.confia.payments.application;

import com.confia.payments.application.PostingAccountRepository.PostingAccountRow;
import com.confia.payments.domain.CreditApplication;
import com.confia.payments.domain.CreditRefundCancellation;
import com.confia.payments.domain.CreditRefundDecision;
import com.confia.payments.domain.CreditRefundDelivery;
import com.confia.payments.domain.CreditRefundPlan;
import com.confia.payments.domain.CreditRefundRequest;
import com.confia.payments.domain.CreditTransferDecision;
import com.confia.payments.domain.CreditTransferPlan;
import com.confia.payments.domain.CreditTransferRequest;
import com.confia.payments.domain.Payment;
import com.confia.payments.domain.PaymentDecision;
import com.confia.payments.domain.PaymentReversalDecision;
import com.confia.payments.domain.PaymentReversalRequest;
import com.confia.payments.domain.RefundStatus;
import com.confia.payments.domain.ReversalStatus;
import com.confia.payments.domain.TransferStatus;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditJson;
import com.confia.shared.security.AuthenticatedActor;
import java.util.UUID;

/**
 * The entries of the payments: {@code payments.payment.registered|confirmed|rejected} and {@code
 * payments.posting_account.updated}. They are built with {@link AuditJson} and carry identifiers, the method, the amount, the
 * status and dates. They never carry a name, a note, the reason of a rejection (only its length) or the whole bank reference
 * (only its last four characters, masked): the free text may name a person and the reference identifies a bank operation.
 */
final class PaymentsAudit {

    static final String PAYMENT = "payments.payment";
    static final String POSTING_ACCOUNT = "payments.posting_account";
    static final String CREDIT_APPLICATION = "payments.credit_application";
    static final String CREDIT_TRANSFER = "payments.credit_transfer";
    static final String CREDIT_REFUND = "payments.credit_refund";

    private static final String ACTOR_KIND_STAFF = "staff";
    private static final String OUTCOME_SUCCESS = "success";

    private PaymentsAudit() {
    }

    /** The registration: cash is born confirmed and posted, a transfer is born declared. */
    static AuditEntry registered(AuthenticatedActor actor, UUID requestId, Payment payment) {
        AuditJson.Builder json = AuditJson.object().text("studentId", payment.studentId().toString())
                .text("method", payment.method().name()).text("status", payment.status().code())
                .text("amount", payment.amount().toPlainString()).text("currency", payment.amount().currency().name())
                .text("receivedOn", payment.receivedOn().toString());
        if (payment.transfer() != null) {
            json.text("reference", payment.transfer().masked());
        }
        if (payment.cashSessionId() != null) {
            json.text("cashSessionId", payment.cashSessionId().toString());
        }
        if (payment.ledgerTransactionId() != null) {
            json.text("ledgerTransactionId", payment.ledgerTransactionId().toString());
        }
        if (payment.notes() != null) {
            json.number("notesLength", payment.notes().length());
        }
        return entry(actor, requestId, PAYMENT + ".registered", payment.id(), null, json.toJson(), null);
    }

    /** The confirmation of a transfer: the status it left, the posting, how many charges received something. */
    static AuditEntry confirmed(AuthenticatedActor actor, UUID requestId, Payment payment, PaymentDecision decision,
            int allocations) {
        return entry(actor, requestId, PAYMENT + ".confirmed", payment.id(),
                AuditJson.object().text("status", "declared").toJson(),
                AuditJson.object().text("status", "confirmed").text("decisionId", decision.id().toString())
                        .text("ledgerTransactionId", decision.ledgerTransactionId().toString())
                        .text("amount", payment.amount().toPlainString()).number("allocations", allocations)
                        .text("reference", payment.transfer().masked()).toJson(),
                decision.decidedBy());
    }

    /** The rejection of a transfer. The reason may name a person, so only its length is recorded. */
    static AuditEntry rejected(AuthenticatedActor actor, UUID requestId, Payment payment, PaymentDecision decision) {
        return entry(actor, requestId, PAYMENT + ".rejected", payment.id(),
                AuditJson.object().text("status", "declared").toJson(),
                AuditJson.object().text("status", "rejected").text("decisionId", decision.id().toString())
                        .number("reasonLength", decision.reason().length())
                        .text("reference", payment.transfer().masked()).toJson(),
                decision.decidedBy());
    }

    /**
     * The request for the reversal of a payment: who asked, for which payment and student and the amount. The reason is free text
     * that may name a person: only its length is in the entry and its SHA-256 is in the {@code reason} column.
     */
    static AuditEntry reversalRequested(AuthenticatedActor actor, UUID requestId, PaymentReversalRequest request) {
        AuditJson.Builder after = AuditJson.object().text("status", ReversalStatus.PENDING.name())
                .text("reversalRequestId", request.id().toString()).text("studentId", request.studentId().toString())
                .text("amount", request.amount().toPlainString()).text("currency", request.amount().currency().name())
                .number("reasonLength", request.reason().length());
        return entry(actor, requestId, PAYMENT + ".reversal_requested", request.paymentId(),
                AuditJson.object().text("status", "confirmed").toJson(), after.toJson(), null, PAYMENT,
                sha256Hex(request.reason().text()));
    }

    /**
     * The approval: the payment moves to reversed and the second person is recorded as the approver, so the trail holds two different
     * actors. It names the REVERSAL transaction and the payment_out movement, and carries the SHA-256 of the reason of the request.
     */
    static AuditEntry reversed(AuthenticatedActor actor, UUID requestId, PaymentReversalRequest request,
            PaymentReversalDecision decision) {
        AuditJson.Builder after = AuditJson.object().text("status", "reversed")
                .text("reversalRequestId", request.id().toString()).text("decisionId", decision.id().toString())
                .text("requestedBy", request.requestedBy().toString()).text("studentId", request.studentId().toString())
                .text("amount", request.amount().toPlainString()).text("currency", request.amount().currency().name())
                .text("ledgerTransactionId", decision.ledgerTransactionId().toString());
        if (decision.cashMovementId() != null) {
            after.text("cashMovementId", decision.cashMovementId().toString());
        }
        return entry(actor, requestId, PAYMENT + ".reversed", request.paymentId(),
                AuditJson.object().text("status", "confirmed").toJson(), after.toJson(), decision.decidedBy(), PAYMENT,
                sha256Hex(request.reason().text()));
    }

    /** The rejection of a request: the payment stays confirmed. Only the length of the reason is recorded; its SHA-256 is the column. */
    static AuditEntry reversalRejected(AuthenticatedActor actor, UUID requestId, PaymentReversalRequest request,
            PaymentReversalDecision decision) {
        AuditJson.Builder after = AuditJson.object().text("status", "confirmed")
                .text("reversalRequestId", request.id().toString()).text("decisionId", decision.id().toString())
                .text("requestedBy", request.requestedBy().toString()).number("reasonLength", decision.reason().length());
        return entry(actor, requestId, PAYMENT + ".reversal_rejected", request.paymentId(),
                AuditJson.object().text("status", "confirmed").toJson(), after.toJson(), decision.decidedBy(), PAYMENT,
                sha256Hex(decision.reason().text()));
    }

    /**
     * The application of the credit balance of a student: who, for which student, the currency, the total and the pairs of payment
     * and charge with the amount each received. Only identifiers and amounts: no name and no free text.
     */
    static AuditEntry creditApplied(AuthenticatedActor actor, UUID requestId, CreditApplication application) {
        String pairs = application.lines().stream()
                .map(line -> line.paymentId() + ">" + line.chargeId() + "=" + line.amount().toPlainString())
                .collect(java.util.stream.Collectors.joining(","));
        String after = AuditJson.object().text("studentId", application.studentId().toString())
                .text("currency", application.amount().currency().name()).text("amount", application.amount().toPlainString())
                .number("lines", application.lines().size()).text("pairs", pairs).toJson();
        return entry(actor, requestId, "payments.credit.applied", application.id(), null, after, null, CREDIT_APPLICATION);
    }

    /**
     * The request to transfer credit to a sibling: who asked, from which student to which, the currency and the amount. The reason is
     * free text that may name a person: only its length is in the entry and its SHA-256 is in the {@code reason} column.
     */
    static AuditEntry creditTransferRequested(AuthenticatedActor actor, UUID requestId, CreditTransferRequest request) {
        String after = AuditJson.object().text("status", TransferStatus.PENDING.name())
                .text("fromStudentId", request.fromStudentId().toString()).text("toStudentId", request.toStudentId().toString())
                .text("currency", request.amount().currency().name()).text("amount", request.amount().toPlainString())
                .number("reasonLength", request.reason().length()).toJson();
        return entry(actor, requestId, "payments.credit.transfer_requested", request.id(), null, after, null, CREDIT_TRANSFER,
                sha256Hex(request.reason().text()));
    }

    /**
     * The approval: the credit moves to the sibling and the second person is recorded as the approver, so the trail holds two
     * different actors. It names the CREDIT_TRANSFER transaction and the pairs of payment and charge with the amount each paid, and
     * carries the SHA-256 of the reason of the request. Only identifiers and amounts: no name and no free text.
     */
    static AuditEntry creditTransferred(AuthenticatedActor actor, UUID requestId, CreditTransferRequest request,
            CreditTransferDecision decision, CreditTransferPlan plan) {
        String pairs = plan.lines().stream()
                .map(line -> line.paymentId() + ">" + line.chargeId() + "=" + line.amount().toPlainString())
                .collect(java.util.stream.Collectors.joining(","));
        String after = AuditJson.object().text("status", TransferStatus.APPROVED.name())
                .text("decisionId", decision.id().toString()).text("requestedBy", request.requestedBy().toString())
                .text("fromStudentId", request.fromStudentId().toString()).text("toStudentId", request.toStudentId().toString())
                .text("currency", request.amount().currency().name()).text("amount", request.amount().toPlainString())
                .text("ledgerTransactionId", decision.ledgerTransactionId().toString()).number("lines", plan.lines().size())
                .text("pairs", pairs).toJson();
        return entry(actor, requestId, "payments.credit.transferred", request.id(),
                AuditJson.object().text("status", TransferStatus.PENDING.name()).toJson(), after, decision.decidedBy(),
                CREDIT_TRANSFER, sha256Hex(request.reason().text()));
    }

    /** The rejection of a request: nothing moves. Only the length of the reason is recorded; its SHA-256 is the column. */
    static AuditEntry creditTransferRejected(AuthenticatedActor actor, UUID requestId, CreditTransferRequest request,
            CreditTransferDecision decision) {
        String after = AuditJson.object().text("status", TransferStatus.REJECTED.name())
                .text("decisionId", decision.id().toString()).text("requestedBy", request.requestedBy().toString())
                .number("reasonLength", decision.reason().length()).toJson();
        return entry(actor, requestId, "payments.credit.transfer_rejected", request.id(),
                AuditJson.object().text("status", TransferStatus.PENDING.name()).toJson(), after, decision.decidedBy(),
                CREDIT_TRANSFER, sha256Hex(decision.reason().text()));
    }

    /** The request to refund credit: nothing moves yet. Only the length of the reason is recorded; its SHA-256 is the column. */
    static AuditEntry creditRefundRequested(AuthenticatedActor actor, UUID requestId, CreditRefundRequest request) {
        String after = AuditJson.object().text("status", RefundStatus.PENDING.name())
                .text("studentId", request.studentId().toString()).text("guardianId", request.guardianId().toString())
                .text("method", request.method().name()).text("currency", request.amount().currency().name())
                .text("amount", request.amount().toPlainString()).number("reasonLength", request.reason().length()).toJson();
        return entry(actor, requestId, "payments.credit.refund_requested", request.id(), null, after, null, CREDIT_REFUND,
                sha256Hex(request.reason().text()));
    }

    /**
     * The approval: the credit is reserved and the second person is recorded as the approver, so the trail holds two different
     * actors. It names the payments and the amount each one gives, and carries the SHA-256 of the reason of the request.
     */
    static AuditEntry creditRefundApproved(AuthenticatedActor actor, UUID requestId, CreditRefundRequest request,
            CreditRefundDecision decision, CreditRefundPlan plan) {
        String reserved = plan.lines().stream().map(line -> line.paymentId() + "=" + line.amount().toPlainString())
                .collect(java.util.stream.Collectors.joining(","));
        String after = AuditJson.object().text("status", RefundStatus.APPROVED.name())
                .text("decisionId", decision.id().toString()).text("requestedBy", request.requestedBy().toString())
                .text("studentId", request.studentId().toString()).text("guardianId", request.guardianId().toString())
                .text("method", request.method().name()).text("currency", request.amount().currency().name())
                .text("amount", request.amount().toPlainString()).number("lines", plan.lines().size())
                .text("reserved", reserved).toJson();
        return entry(actor, requestId, "payments.credit.refund_approved", request.id(),
                AuditJson.object().text("status", RefundStatus.PENDING.name()).toJson(), after, decision.decidedBy(),
                CREDIT_REFUND, sha256Hex(request.reason().text()));
    }

    /** The rejection of a request: nothing is reserved. Only the length of the reason is recorded; its SHA-256 is the column. */
    static AuditEntry creditRefundRejected(AuthenticatedActor actor, UUID requestId, CreditRefundRequest request,
            CreditRefundDecision decision) {
        String after = AuditJson.object().text("status", RefundStatus.REJECTED.name())
                .text("decisionId", decision.id().toString()).text("requestedBy", request.requestedBy().toString())
                .number("reasonLength", decision.reason().length()).toJson();
        return entry(actor, requestId, "payments.credit.refund_rejected", request.id(),
                AuditJson.object().text("status", RefundStatus.PENDING.name()).toJson(), after, decision.decidedBy(),
                CREDIT_REFUND, sha256Hex(decision.reason().text()));
    }

    /** The cancellation of an approved refund: the reservation is released. Only the length of the reason is recorded. */
    static AuditEntry creditRefundCancelled(AuthenticatedActor actor, UUID requestId, CreditRefundRequest request,
            CreditRefundCancellation cancellation) {
        String after = AuditJson.object().text("status", RefundStatus.CANCELLED.name())
                .text("cancellationId", cancellation.id().toString()).text("requestedBy", request.requestedBy().toString())
                .number("reasonLength", cancellation.reason().length()).toJson();
        return entry(actor, requestId, "payments.credit.refund_cancelled", request.id(),
                AuditJson.object().text("status", RefundStatus.APPROVED.name()).toJson(), after, null, CREDIT_REFUND,
                sha256Hex(cancellation.reason().text()));
    }

    /**
     * The delivery: the money left. It names the REFUND transaction and, for cash, the session and the movement; for a transfer, the
     * bank reference masked. The reasons and names never appear.
     */
    static AuditEntry creditRefunded(AuthenticatedActor actor, UUID requestId, CreditRefundRequest request,
            CreditRefundDelivery delivery) {
        AuditJson.Builder json = AuditJson.object().text("status", RefundStatus.DELIVERED.name())
                .text("deliveryId", delivery.id().toString()).text("method", request.method().name())
                .text("studentId", request.studentId().toString()).text("currency", request.amount().currency().name())
                .text("amount", request.amount().toPlainString())
                .text("ledgerTransactionId", delivery.ledgerTransactionId().toString());
        if (delivery.cashSessionId() != null) {
            json.text("cashSessionId", delivery.cashSessionId().toString()).text("cashMovementId",
                    delivery.cashMovementId().toString());
        } else {
            json.text("reference", delivery.transfer().masked());
        }
        return entry(actor, requestId, "payments.credit.refunded", request.id(),
                AuditJson.object().text("status", RefundStatus.APPROVED.name()).toJson(), json.toJson(), null, CREDIT_REFUND);
    }

    /** The SHA-256 of a text in UTF-8, as 64 lowercase hexadecimal characters. */
    static String sha256Hex(String text) {
        return java.util.HexFormat.of().formatHex(
                com.confia.shared.security.Digests.sha256(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    /** The setting of one entry of the posting map: {@code before} is null when the entry was first set. */
    static AuditEntry postingAccountSet(AuthenticatedActor actor, UUID requestId, PostingAccountRow before,
            PostingAccountRow after) {
        return entry(actor, requestId, POSTING_ACCOUNT + ".updated", after.id(), before == null ? null : json(before),
                json(after), null, POSTING_ACCOUNT);
    }

    private static String json(PostingAccountRow row) {
        return AuditJson.object().text("purpose", row.purpose().name())
                .text("ledgerAccountId", row.ledgerAccountId().toString()).number("version", row.version()).toJson();
    }

    private static AuditEntry entry(AuthenticatedActor actor, UUID requestId, String action, UUID entityId, String before,
            String after, UUID approverId) {
        return entry(actor, requestId, action, entityId, before, after, approverId, PAYMENT);
    }

    private static AuditEntry entry(AuthenticatedActor actor, UUID requestId, String action, UUID entityId, String before,
            String after, UUID approverId, String entityType) {
        return entry(actor, requestId, action, entityId, before, after, approverId, entityType, null);
    }

    private static AuditEntry entry(AuthenticatedActor actor, UUID requestId, String action, UUID entityId, String before,
            String after, UUID approverId, String entityType, String reasonHash) {
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF,
                actor.accountId().toString(), null, null, requestId, null, action, entityType, entityId.toString(),
                OUTCOME_SUCCESS, before, after, reasonHash, approverId);
    }
}
