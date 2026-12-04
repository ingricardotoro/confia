package com.confia.charges.web;

import com.confia.charges.application.DecideManualCharge;
import com.confia.charges.application.ManualChargeFilter;
import com.confia.charges.application.ManualChargeView;
import com.confia.charges.application.Page;
import com.confia.charges.application.PageRequest;
import com.confia.charges.application.RequestManualCharge;
import com.confia.charges.application.ViewManualCharges;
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
 * The routes of the manual charges under {@code /api/v1/charges/manual-charge-requests} (docs/cortes/charges-manual-charges.md): the
 * request of a charge outside the plan, the inbox, the detail, and the approval or rejection by ANOTHER person within 72 hours. The
 * permission each route needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}:
 * {@code charges:create} for the request, {@code charges:read} for the reads and {@code charges:approve} for the decisions. The
 * institution is the one of the token, never a member of a request; a request of another institution looks the same as one that does
 * not exist (404). Every amount is rounded by the server, which also computes the tax and the total.
 */
@RestController
@RequestMapping("/api/v1/charges/manual-charge-requests")
public class ManualChargeController {

    private static final String TAG = "charges";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String KEY_DESCRIPTION = "1 to 128 visible characters, unique per request";

    private final RequestManualCharge requestManualCharge;
    private final DecideManualCharge decideManualCharge;
    private final ViewManualCharges viewManualCharges;

    public ManualChargeController(RequestManualCharge requestManualCharge, DecideManualCharge decideManualCharge,
            ViewManualCharges viewManualCharges) {
        this.requestManualCharge = requestManualCharge;
        this.decideManualCharge = decideManualCharge;
        this.viewManualCharges = viewManualCharges;
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "requestManualCharge", tags = TAG, summary = "Requests a manual charge",
            description = "Requests a charge outside the plan: the concept, the month, the base amount, the due date and a reason of 20 "
                    + "to 500 characters. The server computes the tax with the rate in force for the month and the total (base plus "
                    + "tax); nothing is posted and the balance of the student does not change until ANOTHER person approves it within "
                    + "72 hours. The Idempotency-Key header is required and stored permanently on the request: the same key and the "
                    + "same body answer the same request, the same key with another body answers 422 idempotency-payload-mismatch. "
                    + "Needs the permission charges:create.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "charges:create")))
    @ApiResponse(responseCode = "201", description = "The pending request (or the request the key already produced)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ManualChargeRequestResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted "
                    + "(token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold charges:create, or the Origin is missing or not allowed "
                    + "(forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The student or the concept does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The student or the concept is inactive (inactive-reference), the student has no enrollment "
                    + "(student-not-enrolled), the tax rate of the concept cannot be applied (manual-charge-tax-unavailable) or the "
                    + "posting accounts are incomplete (posting-accounts-incomplete)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public ManualChargeRequestResponse request(
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ManualChargeRequestBody body) {
        ManualChargeView view = requestManualCharge.request(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, new RequestManualCharge.Command(body.studentId(), body.paymentConceptId(), body.periodStart(),
                        body.amount().amount(), body.amount().currency(), body.dueOn(), body.reason()));
        return ManualChargeRequestResponse.of(view);
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listManualChargeRequests", tags = TAG, summary = "Lists the requests for a manual charge",
            description = "One page of the requests, filtered by derived status (a request nobody decided is EXPIRED after 72 hours) and "
                    + "by student, sorted by one of requestedAt, dueOn or total (sort=field or field,asc|desc; requestedAt descending "
                    + "by default). page counts from 0, size defaults to 50 and is at most 200. Needs the permission charges:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "charges:read")))
    @ApiResponse(responseCode = "200", description = "One page of requests",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ManualChargePageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted "
                    + "(token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold charges:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public ManualChargePageResponse list(
            @Parameter(description = "Only requests with this derived status")
            @RequestParam(name = "status", required = false) @Pattern(regexp = "PENDING|APPROVED|REJECTED|EXPIRED") String status,
            @Parameter(description = "Only requests for this student")
            @RequestParam(name = "studentId", required = false) UUID studentId,
            @Parameter(description = "requestedAt, dueOn or total, with ,asc or ,desc; requestedAt,desc when absent")
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        PageRequest request = PageRequest.of(page, size, sort, ManualChargeFilter.SORT_FIELDS, "requestedAt", false);
        Page<ManualChargeView> result = viewManualCharges.list(RequestContext.actor(), RequestContext.requestId(),
                new ManualChargeFilter(status, studentId), request);
        return new ManualChargePageResponse(result.items().stream().map(ManualChargeRequestResponse::of).toList(),
                result.total(), result.page(), result.size());
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getManualChargeRequest", tags = TAG, summary = "Gets a request for a manual charge",
            description = "The request with its derived status and its decision, when it has one. Needs the permission charges:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "charges:read")))
    @ApiResponse(responseCode = "200", description = "The request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ManualChargeRequestResponse.class)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted "
                    + "(token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold charges:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public ManualChargeRequestResponse get(@PathVariable("id") UUID id) {
        return ManualChargeRequestResponse.of(viewManualCharges.get(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "approveManualChargeRequest", tags = TAG, summary = "Approves a request for a manual charge",
            description = "Approves a pending request within 72 hours of the request: the ledger posts the charge, the MANUAL charge is "
                    + "created and the account of the student owes it, in one database transaction. Whoever made the request cannot "
                    + "approve it. The tax is computed again with the rate in force for the month and must be the one the request "
                    + "showed. The Idempotency-Key header is required and stored permanently on the decision: the same key answers "
                    + "the same approval, the same key with another request answers 422 idempotency-payload-mismatch. Needs the "
                    + "permission charges:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "charges:approve")))
    @ApiResponse(responseCode = "200", description = "The approved request (or the request the key already approved)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ManualChargeRequestResponse.class)))
    @ApiResponse(responseCode = "400", description = "The Idempotency-Key is not valid (idempotency-key-missing, validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted "
                    + "(token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold charges:approve, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the actor made the request (self-approval-forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The request was already decided (manual-charge-already-decided), expired (approval-expired), its terms "
                    + "changed (manual-charge-terms-changed), its concept is inactive (inactive-reference), the posting accounts "
                    + "are incomplete (posting-accounts-incomplete) or the account of the student is under review "
                    + "(student-account-under-review)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public ManualChargeRequestResponse approve(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        return ManualChargeRequestResponse.of(decideManualCharge.approve(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "rejectManualChargeRequest", tags = TAG, summary = "Rejects a request for a manual charge",
            description = "Rejects a pending request within 72 hours of the request, with a reason of 20 to 500 characters: nothing is "
                    + "posted. Whoever made the request cannot reject it. The Idempotency-Key header is required and stored "
                    + "permanently on the decision. Needs the permission charges:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "charges:approve")))
    @ApiResponse(responseCode = "200", description = "The rejected request (or the request the key already rejected)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ManualChargeRequestResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted "
                    + "(token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold charges:approve, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the actor made the request (self-approval-forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The request was already decided (manual-charge-already-decided) or expired (approval-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public ManualChargeRequestResponse reject(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ManualChargeRejectBody body) {
        return ManualChargeRequestResponse.of(decideManualCharge.reject(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id, body.reason()));
    }
}
