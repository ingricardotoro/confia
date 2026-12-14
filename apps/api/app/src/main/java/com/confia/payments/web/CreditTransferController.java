package com.confia.payments.web;

import com.confia.payments.application.CreditTransferView;
import com.confia.payments.application.DecideCreditTransfer;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.RequestCreditTransfer;
import com.confia.payments.application.TransferFilter;
import com.confia.payments.application.ViewCreditSiblings;
import com.confia.payments.application.ViewCreditTransfers;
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
 * The routes of the transfer of the credit balance of a student to a sibling under {@code /api/v1/payments}
 * (docs/cortes/payments-credit-transfer.md): the siblings with what each owes, the request, the inbox, the detail, and the approval or
 * rejection by ANOTHER person within 72 hours. The permission each route needs is decided before the controller runs, by the
 * permission decider over {@code PermissionedEndpoints}: {@code payments:void} for the request, {@code payments:read} for the reads and
 * {@code payments:approve} for the decisions. The institution is the one of the token, never a member of a request; a request or a
 * student of another institution looks the same as one that does not exist (404). Every amount is rounded by the server.
 */
@RestController
@RequestMapping("/api/v1/payments/credit-transfers")
public class CreditTransferController {

    private static final String TAG = "payments";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String KEY_DESCRIPTION = "1 to 128 visible characters, unique per request";
    private static final String UNAUTHENTICATED = "No credential (authentication-required), or a credential that cannot be accepted "
            + "(token-expired, token-invalid)";

    private final ViewCreditSiblings viewSiblings;
    private final RequestCreditTransfer requestTransfer;
    private final DecideCreditTransfer decideTransfer;
    private final ViewCreditTransfers viewTransfers;

    public CreditTransferController(ViewCreditSiblings viewSiblings, RequestCreditTransfer requestTransfer,
            DecideCreditTransfer decideTransfer, ViewCreditTransfers viewTransfers) {
        this.viewSiblings = viewSiblings;
        this.requestTransfer = requestTransfer;
        this.decideTransfer = decideTransfer;
        this.viewTransfers = viewTransfers;
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/siblings", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listCreditSiblings", tags = TAG, summary = "Lists the siblings of a student with what each one owes",
            description = "The students that share a guardian with a current link with the student, each with what it owes per "
                    + "currency (the sum pending on its open charges; only the currencies in which it owes something). It is a "
                    + "picture of one moment: the approval plans the transfer again under the locks. Needs the permission "
                    + "payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "The siblings",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditSiblingsResponse.class)))
    @ApiResponse(responseCode = "400", description = "The student is missing or is not an identifier (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The student does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditSiblingsResponse siblings(
            @Parameter(required = true, description = "The student whose siblings are listed")
            @RequestParam(name = "studentId") UUID studentId) {
        return CreditSiblingsResponse.of(studentId, viewSiblings.view(RequestContext.actor(), RequestContext.requestId(), studentId));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "requestCreditTransfer", tags = TAG, summary = "Requests the transfer of credit to a sibling",
            description = "Requests to move part or all of the credit balance of a student to pay the open charges of a sibling, with "
                    + "a reason of 20 to 500 characters. Nothing is posted and nothing is allocated until ANOTHER person approves it "
                    + "within 72 hours. The two students must share a guardian with a current link, and the amount (HNL, at most two "
                    + "decimals) must fit the credit of the source and what the sibling owes. The Idempotency-Key header is "
                    + "required and stored permanently on the request: the same key and the same body answer the same request, the "
                    + "same key with another body answers 422 idempotency-payload-mismatch. Needs the permission payments:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:void")))
    @ApiResponse(responseCode = "201", description = "The pending request (or the request the key already produced)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditTransferResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:void, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "A student does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The students are the same or are not siblings (not-a-sibling), the amount is more than the credit of the "
                    + "source or than the sibling owes (transfer-exceeds-available), or the Idempotency-Key was used for another "
                    + "request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditTransferResponse request(
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreditTransferRequestBody body) {
        return CreditTransferResponse.of(requestTransfer.request(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, body.fromStudentId(), body.toStudentId(), body.amount().amount(), body.reason()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listCreditTransfers", tags = TAG, summary = "Lists the requests to transfer credit to a sibling",
            description = "One page of the requests, filtered by derived status (a request nobody decided is EXPIRED after 72 hours) "
                    + "and by student (the one that gives the credit or the one that receives it), sorted by requestedAt or amount "
                    + "(sort=field or field,asc|desc; requestedAt descending by default). page counts from 0, size defaults to 50 "
                    + "and is at most 200. Needs the permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "One page of requests",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditTransferPageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditTransferPageResponse list(
            @Parameter(description = "Only requests with this derived status")
            @RequestParam(name = "status", required = false) @Pattern(regexp = "PENDING|APPROVED|REJECTED|EXPIRED") String status,
            @Parameter(description = "Only requests that give credit from or to this student")
            @RequestParam(name = "studentId", required = false) UUID studentId,
            @Parameter(description = "requestedAt or amount, with ,asc or ,desc; requestedAt,desc when absent")
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        PageRequest request = PageRequest.of(page, size, sort, TransferFilter.SORT_FIELDS, "requestedAt", false);
        Page<CreditTransferView> result = viewTransfers.list(RequestContext.actor(), RequestContext.requestId(),
                new TransferFilter(status, studentId), request);
        return new CreditTransferPageResponse(result.items().stream().map(CreditTransferResponse::of).toList(), result.total(),
                result.page(), result.size());
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getCreditTransfer", tags = TAG, summary = "Gets a request to transfer credit to a sibling",
            description = "The request with its derived status, its decision and, once approved, the payment and charge pairs it "
                    + "paid. Needs the permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "The request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditTransferResponse.class)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditTransferResponse get(@PathVariable("id") UUID id) {
        return CreditTransferResponse.of(viewTransfers.get(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "approveCreditTransfer", tags = TAG, summary = "Approves the transfer of credit to a sibling",
            description = "Approves a pending request within 72 hours of the request: the ledger posts a CREDIT_TRANSFER that debits "
                    + "the receivable of the source student and credits the one of the sibling for the amount, dated today in "
                    + "America/Tegucigalpa, and the amount is applied at once to the open charges of the sibling, paid by the "
                    + "payments of the source student oldest first, in one database transaction under the locks of both student "
                    + "accounts. Everything is checked again under the locks (the guardian link, the credit of the source, what the "
                    + "sibling owes). Whoever made the request cannot approve it. The Idempotency-Key header is required and stored "
                    + "permanently on the decision: the same key answers the same approval, the same key with another request "
                    + "answers 422 idempotency-payload-mismatch. Needs the permission payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The approved request (or the request the key already approved)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditTransferResponse.class)))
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
            description = "The request was already decided (credit-transfer-already-decided) or expired (approval-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The students are no longer siblings (not-a-sibling), the credit of the source or what the sibling owes no "
                    + "longer covers the amount (transfer-exceeds-available), or the Idempotency-Key was used for another request "
                    + "(idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditTransferResponse approve(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        return CreditTransferResponse.of(decideTransfer.approve(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "rejectCreditTransfer", tags = TAG, summary = "Rejects the transfer of credit to a sibling",
            description = "Rejects a pending request with a reason of 20 to 500 characters: nothing is posted and nothing is "
                    + "allocated. The reason is kept only in the decision. Whoever made the request cannot reject it. The "
                    + "Idempotency-Key header is required and stored permanently on the decision. Needs the permission "
                    + "payments:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:approve")))
    @ApiResponse(responseCode = "200", description = "The rejected request (or the request the key already rejected)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditTransferResponse.class)))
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
            description = "The request was already decided (credit-transfer-already-decided) or expired (approval-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditTransferResponse reject(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreditTransferReasonBody body) {
        return CreditTransferResponse.of(decideTransfer.reject(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id, body.reason()));
    }
}
