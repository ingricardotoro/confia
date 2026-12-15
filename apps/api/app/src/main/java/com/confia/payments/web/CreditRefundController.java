package com.confia.payments.web;

import com.confia.payments.application.CreditRefundView;
import com.confia.payments.application.DecideCreditRefund;
import com.confia.payments.application.DeliverCreditRefund;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.RefundFilter;
import com.confia.payments.application.RequestCreditRefund;
import com.confia.payments.application.ViewCreditRefunds;
import com.confia.shared.web.openapi.ContractSchemas;
import com.confia.shared.web.ratelimit.RateLimitKey;
import com.confia.shared.web.ratelimit.RateLimited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.extensions.Extension;
import io.swagger.v3.oas.annotations.extensions.ExtensionProperty;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The routes of the refund of the credit balance of a student to a guardian under {@code /api/v1/payments}
 * (docs/cortes/payments-credit-refund.md): the request, the inbox, the detail, the approval or rejection by ANOTHER person within 72
 * hours, the cancellation of an approved refund and the delivery, which is the moment the money leaves. The permission each route
 * needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}: {@code payments:void}
 * for the request, {@code payments:read} for the reads, {@code payments:approve} for the decisions and the cancellation, {@code
 * cashbox:create} for the delivery of cash (the cashier hands the money over from her own open session) and {@code payments:create}
 * for the delivery by transfer. The institution is the one of the token, never a member of a request; a request or a student of
 * another institution looks the same as one that does not exist (404). Every amount is rounded by the server.
 */
@RestController
@RequestMapping("/api/v1/payments/credit-refunds")
public class CreditRefundController {

    private static final String TAG = "payments";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String KEY_DESCRIPTION = "1 to 128 visible characters, unique per request";
    private static final String UNAUTHENTICATED = "No credential (authentication-required), or a credential that cannot be accepted "
            + "(token-expired, token-invalid)";

    private final RequestCreditRefund requestRefund;
    private final DecideCreditRefund decideRefund;
    private final DeliverCreditRefund deliverRefund;
    private final ViewCreditRefunds viewRefunds;

    public CreditRefundController(RequestCreditRefund requestRefund, DecideCreditRefund decideRefund,
            DeliverCreditRefund deliverRefund, ViewCreditRefunds viewRefunds) {
        this.requestRefund = requestRefund;
        this.decideRefund = decideRefund;
        this.deliverRefund = deliverRefund;
        this.viewRefunds = viewRefunds;
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "requestCreditRefund", tags = TAG, summary = "Requests the refund of credit to a guardian",
            description = "Requests to give part or all of the credit balance of a student back to a guardian with a current link "
                    + "with the student, in cash or by bank transfer, with a reason of 20 to 500 characters. Nothing is reserved, "
                    + "posted or handed over until ANOTHER person approves it within 72 hours, and the money leaves only when the "
                    + "refund is delivered. The amount (HNL, at most two decimals) must fit the credit that nothing reserves. The "
                    + "Idempotency-Key header is required and stored permanently on the request: the same key and the same body "
                    + "answer the same request, the same key with another body answers 422 idempotency-payload-mismatch. Needs "
                    + "the permission payments:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:void")))
    @ApiResponse(responseCode = "201", description = "The pending request (or the request the key already produced)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:void, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The student does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The guardian has no current link with the student (not-a-guardian-of-student), the amount is more than "
                    + "the credit that nothing reserves (refund-exceeds-available), or the Idempotency-Key was used for another "
                    + "request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse request(
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreditRefundRequestBody body) {
        return CreditRefundResponse.of(requestRefund.request(RequestContext.actor(), RequestContext.requestId(), idempotencyKey,
                body.studentId(), body.guardianId(), body.method(), body.amount().amount(), body.reason()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listCreditRefunds", tags = TAG, summary = "Lists the requests to refund credit",
            description = "One page of the requests, filtered by derived status (a request nobody decided is EXPIRED after 72 "
                    + "hours) and by student, sorted by requestedAt or amount (sort=field or field,asc|desc; requestedAt "
                    + "descending by default). page counts from 0, size defaults to 50 and is at most 200. Needs the permission "
                    + "payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "One page of requests",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundPageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundPageResponse list(
            @Parameter(description = "Only requests with this derived status")
            @RequestParam(name = "status", required = false)
            @Pattern(regexp = "PENDING|APPROVED|REJECTED|EXPIRED|CANCELLED|DELIVERED") String status,
            @Parameter(description = "Only requests that refund the credit of this student")
            @RequestParam(name = "studentId", required = false) UUID studentId,
            @Parameter(description = "requestedAt or amount, with ,asc or ,desc; requestedAt,desc when absent")
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        PageRequest request = PageRequest.of(page, size, sort, RefundFilter.SORT_FIELDS, "requestedAt", false);
        Page<CreditRefundView> result = viewRefunds.list(RequestContext.actor(), RequestContext.requestId(),
                new RefundFilter(status, studentId), request);
        return new CreditRefundPageResponse(result.items().stream().map(CreditRefundResponse::of).toList(), result.total(),
                result.page(), result.size());
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getCreditRefund", tags = TAG, summary = "Gets a request to refund credit",
            description = "The request with its derived status, its decision, cancellation and delivery and, once approved, the "
                    + "part of each payment it reserves. Needs the permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "The request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse get(@PathVariable("id") UUID id) {
        return CreditRefundResponse.of(viewRefunds.get(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "approveCreditRefund", tags = TAG, summary = "Approves the refund of credit",
            description = "Approves a pending request within 72 hours of the request: under the lock of the receivable sub-account "
                    + "of the student the amount is RESERVED from the payments of the student, oldest first, so the credit that can "
                    + "be applied, transferred or refunded again falls by that amount. The approval writes no ledger entry and "
                    + "touches no cash: that is the delivery. Everything is checked again under the lock (the guardian link, the "
                    + "credit that nothing reserves). Whoever made the request cannot approve it. The Idempotency-Key header is "
                    + "required and stored permanently on the decision: the same key answers the same approval, the same key with "
                    + "another request answers 422 idempotency-payload-mismatch. Needs the permission payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The approved request (or the request the key already approved)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "400", description = "The Idempotency-Key is not valid (idempotency-key-missing, validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:approve, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the actor made the request (self-approval-forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The request was already decided, cancelled or delivered (credit-refund-already-decided) or expired "
                    + "(approval-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The guardian no longer has a current link with the student (not-a-guardian-of-student), the credit that "
                    + "nothing reserves no longer covers the amount (refund-exceeds-available), or the Idempotency-Key was used "
                    + "for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse approve(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        return CreditRefundResponse.of(decideRefund.approve(RequestContext.actor(), RequestContext.requestId(), idempotencyKey,
                id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "rejectCreditRefund", tags = TAG, summary = "Rejects the refund of credit",
            description = "Rejects a pending request with a reason of 20 to 500 characters: nothing is reserved. The reason is kept "
                    + "only in the decision. Whoever made the request cannot reject it. The Idempotency-Key header is required and "
                    + "stored permanently on the decision. Needs the permission payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The rejected request (or the request the key already rejected)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:approve, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the actor made the request (self-approval-forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The request was already decided, cancelled or delivered (credit-refund-already-decided) or expired "
                    + "(approval-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse reject(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreditRefundReasonBody body) {
        return CreditRefundResponse.of(decideRefund.reject(RequestContext.actor(), RequestContext.requestId(), idempotencyKey, id,
                body.reason()));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "cancelCreditRefund", tags = TAG, summary = "Cancels an approved refund of credit",
            description = "Cancels an approved refund that was not delivered, with a reason of 20 to 500 characters: the "
                    + "reservation is released and the credit is available again. A pending refund is rejected, not cancelled, "
                    + "and a delivered one cannot be cancelled. The reason is kept only in the cancellation. The Idempotency-Key "
                    + "header is required and stored permanently on the cancellation. Needs the permission payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The cancelled request (or the request the key already cancelled)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:approve, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "Nobody approved it yet (credit-refund-not-approved), or it was rejected, cancelled or delivered "
                    + "(credit-refund-already-decided)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse cancel(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreditRefundReasonBody body) {
        return CreditRefundResponse.of(decideRefund.cancel(RequestContext.actor(), RequestContext.requestId(), idempotencyKey, id,
                body.reason()));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/deliver-cash", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "deliverCreditRefundInCash", tags = TAG, summary = "Delivers an approved cash refund",
            description = "The cashier hands the money over: in one database transaction, under the lock of the receivable "
                    + "sub-account of the student, the ledger posts a REFUND that debits that sub-account and credits the cash "
                    + "account of the payments map for the amount, dated today in America/Tegucigalpa, and a refund_out movement "
                    + "subtracts the amount from the expected cash of the OPEN session of the cashier who calls. Only a refund "
                    + "that asked for cash, was approved and was neither cancelled nor delivered can be delivered, once. The "
                    + "Idempotency-Key header is required and stored permanently on the delivery: the same key answers the same "
                    + "delivery. Needs the permission cashbox:create.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "cashbox:create")))
    @ApiResponse(responseCode = "200", description = "The delivered request (or the request the key already delivered)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The Idempotency-Key is not valid (idempotency-key-missing, validation-failed), or the refund asked for a "
                    + "transfer (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold cashbox:create, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The cashier has no open cash session (cash-session-not-open), the session holds less cash than the amount "
                    + "(cash-expected-negative), nobody approved it yet (credit-refund-not-approved), or it was rejected, "
                    + "cancelled or already delivered (credit-refund-already-decided), or the payments map is incomplete "
                    + "(posting-accounts-incomplete)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse deliverCash(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        return CreditRefundResponse.of(deliverRefund.deliverCash(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/deliver-transfer", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "deliverCreditRefundByTransfer", tags = TAG, summary = "Delivers an approved refund by bank transfer",
            description = "Whoever made the bank transfer records it with the bank and the reference (never an account number): in "
                    + "one database transaction, under the lock of the receivable sub-account of the student, the ledger posts a "
                    + "REFUND that debits that sub-account and credits the bank account of the payments map for the amount, "
                    + "dated today in America/Tegucigalpa. Only a refund that asked for a transfer, was approved and was neither "
                    + "cancelled nor delivered can be delivered, once. The Idempotency-Key header is required and stored "
                    + "permanently on the delivery. Needs the permission payments:create.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:create")))
    @ApiResponse(responseCode = "200", description = "The delivered request (or the request the key already delivered)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditRefundResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing), or the refund "
                    + "asked for cash (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:create, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "Nobody approved it yet (credit-refund-not-approved), or it was rejected, cancelled or already delivered "
                    + "(credit-refund-already-decided), or the payments map is incomplete (posting-accounts-incomplete)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditRefundResponse deliverTransfer(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreditRefundTransferBody body) {
        return CreditRefundResponse.of(deliverRefund.deliverTransfer(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id, body.bankName(), body.reference()));
    }
}
