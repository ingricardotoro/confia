package com.confia.payments.web;

import com.confia.payments.application.DecidePaymentReversal;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.PaymentReversalView;
import com.confia.payments.application.RequestPaymentReversal;
import com.confia.payments.application.ReversalFilter;
import com.confia.payments.application.ViewPaymentReversals;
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
 * The routes of the reversal of a payment under {@code /api/v1/payments} (docs/cortes/payments-reversal.md): the request to undo a
 * confirmed payment, the inbox, the detail, and the approval or rejection by ANOTHER person within 72 hours. The permission each route
 * needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}: {@code payments:void}
 * for the request, {@code payments:read} for the reads and {@code payments:approve} for the decisions. The institution is the one of
 * the token, never a member of a request; a request or a payment of another institution (or, for a reader limited to its own, of
 * another cashier) looks the same as one that does not exist (404). Every amount is rounded by the server.
 */
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentReversalController {

    private static final String TAG = "payments";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String KEY_DESCRIPTION = "1 to 128 visible characters, unique per request";
    private static final String UNAUTHENTICATED = "No credential (authentication-required), or a credential that cannot be accepted "
            + "(token-expired, token-invalid)";

    private final RequestPaymentReversal requestReversal;
    private final DecidePaymentReversal decideReversal;
    private final ViewPaymentReversals viewReversals;

    public PaymentReversalController(RequestPaymentReversal requestReversal, DecidePaymentReversal decideReversal,
            ViewPaymentReversals viewReversals) {
        this.requestReversal = requestReversal;
        this.decideReversal = decideReversal;
        this.viewReversals = viewReversals;
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{paymentId}/reversal-requests", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "requestPaymentReversal", tags = TAG, summary = "Requests the reversal of a confirmed payment",
            description = "Requests to undo a confirmed payment in full, with a reason of 20 to 500 characters. Nothing is posted, no "
                    + "cash moves and the payment does not change until ANOTHER person approves it within 72 hours. A cash payment "
                    + "can be reversed only while the cash session where it was collected is still open. Only one request per "
                    + "payment waits at a time. The Idempotency-Key header is required and stored permanently on the request: the "
                    + "same key and the same body answer the same request, the same key with another body answers 422 "
                    + "idempotency-payload-mismatch. Needs the permission payments:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:void")))
    @ApiResponse(responseCode = "201", description = "The pending request (or the request the key already produced)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = PaymentReversalResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:void, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The payment does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The payment is not confirmed or was reversed (payment-not-reversible), it already has a pending request "
                    + "(payment-reversal-pending), its cash session is not open (cash-session-not-open) or an invoice was issued for it "
                    + "(payment-invoiced: it is not reversed until the invoice is voided; a credit note does not free it)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public PaymentReversalResponse request(@PathVariable("paymentId") UUID paymentId,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReversalReasonBody body) {
        return PaymentReversalResponse.of(requestReversal.request(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, paymentId, body.reason()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/reversal-requests", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listPaymentReversalRequests", tags = TAG, summary = "Lists the requests for the reversal of a payment",
            description = "One page of the requests, filtered by derived status (a request nobody decided is EXPIRED after 72 hours) "
                    + "and by student, sorted by requestedAt or amount (sort=field or field,asc|desc; requestedAt descending by "
                    + "default). A cashier sees only the requests on the payments it registered. page counts from 0, size defaults "
                    + "to 50 and is at most 200. Needs the permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "One page of requests",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = PaymentReversalPageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public PaymentReversalPageResponse list(
            @Parameter(description = "Only requests with this derived status")
            @RequestParam(name = "status", required = false) @Pattern(regexp = "PENDING|APPROVED|REJECTED|EXPIRED") String status,
            @Parameter(description = "Only requests for payments of this student")
            @RequestParam(name = "studentId", required = false) UUID studentId,
            @Parameter(description = "requestedAt or amount, with ,asc or ,desc; requestedAt,desc when absent")
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        PageRequest request = PageRequest.of(page, size, sort, ReversalFilter.SORT_FIELDS, "requestedAt", false);
        Page<PaymentReversalView> result = viewReversals.list(RequestContext.actor(), RequestContext.requestId(),
                new ReversalFilter(status, studentId, null), request);
        return new PaymentReversalPageResponse(result.items().stream().map(PaymentReversalResponse::of).toList(),
                result.total(), result.page(), result.size());
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/reversal-requests/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getPaymentReversalRequest", tags = TAG, summary = "Gets a request for the reversal of a payment",
            description = "The request with its derived status and its decision, when it has one. Needs the permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "The request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = PaymentReversalResponse.class)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist for the reader in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public PaymentReversalResponse get(@PathVariable("id") UUID id) {
        return PaymentReversalResponse.of(viewReversals.get(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/reversal-requests/{id}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "approvePaymentReversalRequest", tags = TAG, summary = "Approves the reversal of a payment",
            description = "Approves a pending request within 72 hours of the request: the ledger posts a REVERSAL that mirrors the "
                    + "posting of the payment, dated today in America/Tegucigalpa, a cash payment takes its money out of the cash "
                    + "session where it was collected (a payment_out movement; the session must still be open), and the payment "
                    + "becomes reversed, in one database transaction. The payment is not edited beyond its status and what it "
                    + "applied to the charges stops counting. Whoever made the request cannot approve it. The Idempotency-Key "
                    + "header is required and stored permanently on the decision: the same key answers the same approval, the same "
                    + "key with another request answers 422 idempotency-payload-mismatch. Needs the permission payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The approved request (or the request the key already approved)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = PaymentReversalResponse.class)))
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
            description = "The request was already decided (payment-reversal-already-decided), expired (approval-expired), the "
                    + "payment is no longer reversible (payment-not-reversible), its cash session is not open "
                    + "(cash-session-not-open), the expected cash would end below zero (cash-expected-negative) or an invoice was issued for "
                    + "the payment after the request (payment-invoiced)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public PaymentReversalResponse approve(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        return PaymentReversalResponse.of(decideReversal.approve(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/reversal-requests/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "rejectPaymentReversalRequest", tags = TAG, summary = "Rejects the reversal of a payment",
            description = "Rejects a pending request with a reason of 20 to 500 characters: nothing is posted and the payment stays "
                    + "confirmed. The reason is kept only in the decision. Whoever made the request cannot reject it. The "
                    + "Idempotency-Key header is required and stored permanently on the decision. Needs the permission "
                    + "payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The rejected request (or the request the key already rejected)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = PaymentReversalResponse.class)))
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
            description = "The request was already decided (payment-reversal-already-decided) or expired (approval-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public PaymentReversalResponse reject(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReversalReasonBody body) {
        return PaymentReversalResponse.of(decideReversal.reject(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id, body.reason()));
    }
}
