package com.confia.invoicing.web;

import com.confia.invoicing.application.CaiRangeView;
import com.confia.invoicing.application.ManageCaiRanges;
import com.confia.invoicing.application.Page;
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
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The five routes of {@code /api/v1/invoicing/cai-ranges} (docs/cortes/invoicing-cai-ranges.md). The permission each route
 * needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}: {@code
 * invoicing:read} for the list and the detail, {@code invoicing:configure} for the registration, {@code
 * invoicing:approve-configuration} for the activation (the Super Administrator only, docs/03 section 5.3) and {@code
 * invoicing:approve} for the suspension. The institution and the actor are the ones of the token, never
 * members of a request, and nothing is edited or deleted: a range is registered, activated by another person, and
 * suspended. A configuration write takes no {@code Idempotency-Key} (the precedent of the catalog); repeating one is refused
 * by the status or the overlap.
 */
@RestController
@RequestMapping("/api/v1/invoicing/cai-ranges")
public class CaiRangeController {

    private static final String TAG = "invoicing-cai-ranges";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;

    private final ManageCaiRanges caiRanges;

    public CaiRangeController(ManageCaiRanges caiRanges) {
        this.caiRanges = caiRanges;
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listCaiRanges", tags = TAG, summary = "Lists the CAI ranges",
            description = "One page of the CAI ranges of the institution of the token, with their consumption as of today "
                    + "in Honduras, optionally filtered by the status they show (an overdue pending or active range "
                    + "shows expired). Needs the permission invoicing:read. page counts from 0, size defaults to 50 and "
                    + "is at most 200, sort is a field of issuanceDeadline, authorizedOn or createdAt optionally "
                    + "followed by ,asc or ,desc (the nearest deadline first when absent).",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "One page of the CAI ranges",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CaiRangePageResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "A parameter is out of range, the sort field or the status is not allowed (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CaiRangePageResponse list(
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size,
            @Parameter(description = "Field of issuanceDeadline, authorizedOn or createdAt, optionally followed by ,asc or ,desc")
            @RequestParam(name = "sort", required = false) @Size(max = 40) String sort,
            @Parameter(description = "Only the ranges that show this status",
                    schema = @Schema(allowableValues = {"pending", "active", "exhausted", "expired", "suspended"}))
            @RequestParam(name = "status", required = false)
            @Pattern(regexp = "^(pending|active|exhausted|expired|suspended)$") String status) {
        Page<CaiRangeView> result = caiRanges.list(RequestContext.actor(), RequestContext.requestId(), page, size,
                sort, status);
        return new CaiRangePageResponse(result.items().stream().map(CaiRangeController::toResponse).toList(),
                result.total(), result.page(), result.size());
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "registerCaiRange", tags = TAG, summary = "Registers a CAI range",
            description = "Registers what the SAR authorized, as pending; another person with "
                    + "invoicing:approve-configuration activates it. The numbers must not overlap those of another range of the same establishment, emission "
                    + "point and document type, whatever its status. What is registered can never be edited. Needs the "
                    + "permission invoicing:configure.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:configure")))
    @ApiResponse(responseCode = "201", description = "The range registered, pending",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CaiRangeResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body is not valid: bounds out of order or out of range, a deadline that is not after the "
                    + "authorization, a malformed CAI or code (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:configure, or the Origin is missing or "
                    + "not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The numbers overlap another range of the same combination (cai-range-overlap)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CaiRangeResponse register(@Valid @RequestBody RegisterCaiRangeRequest request) {
        return toResponse(caiRanges.register(RequestContext.actor(), RequestContext.requestId(), request.cai(),
                request.documentType(), request.establishmentCode(), request.emissionPointCode(), request.rangeFrom(),
                request.rangeTo(), request.authorizedOn(), request.issuanceDeadline()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getCaiRange", tags = TAG, summary = "Reads a CAI range",
            description = "The range with its consumption as of today in Honduras. Needs the permission invoicing:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "The CAI range",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CaiRangeResponse.class)))
    @ApiResponse(responseCode = "400", description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The range does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CaiRangeResponse get(@PathVariable("id") UUID id) {
        return toResponse(caiRanges.get(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/activation", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "activateCaiRange", tags = TAG, summary = "Activates a pending CAI range",
            description = "Activates a pending range. It takes no body. The person who registered the range cannot "
                    + "activate it (self-approval-forbidden); a range past its deadline in Honduras cannot be activated "
                    + "(cai-range-expired); at most one range per establishment, emission point and document type is "
                    + "active (cai-range-active-exists). Needs the permission invoicing:approve-configuration, which only the "
                    + "Super Administrator holds.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:approve-configuration")))
    @ApiResponse(responseCode = "200", description = "The range, active",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CaiRangeResponse.class)))
    @ApiResponse(responseCode = "400", description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:approve-configuration, it is the one that registered "
                    + "the range (self-approval-forbidden), or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The range does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The range is not pending (invalid-cai-range-state), its deadline passed "
                    + "(cai-range-expired), or another range of the same combination is active (cai-range-active-exists)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CaiRangeResponse activate(@PathVariable("id") UUID id) {
        return toResponse(caiRanges.activate(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/{id}/suspension", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "suspendCaiRange", tags = TAG, summary = "Suspends a CAI range",
            description = "Suspends a pending or an active range with a reason. There is no reactivation, and the numbers "
                    + "of a suspended range cannot be registered again (they still count for the overlap): issuing "
                    + "again takes a new SAR authorization with other numbers. Needs the permission invoicing:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:approve")))
    @ApiResponse(responseCode = "200", description = "The range, suspended",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CaiRangeResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the identifier is not valid: a blank or too long reason (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:approve, or the Origin is missing or "
                    + "not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The range does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The range is neither pending nor active (invalid-cai-range-state)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CaiRangeResponse suspend(@PathVariable("id") UUID id, @Valid @RequestBody SuspendCaiRangeRequest request) {
        return toResponse(caiRanges.suspend(RequestContext.actor(), RequestContext.requestId(), id, request.reason()));
    }

    private static CaiRangeResponse toResponse(CaiRangeView view) {
        CaiRangeView.ConsumptionView c = view.consumption();
        return new CaiRangeResponse(view.id(), view.cai(), view.documentType(), view.establishmentCode(),
                view.emissionPointCode(), view.rangeFrom(), view.rangeTo(), view.currentNumber(), view.authorizedOn(),
                view.issuanceDeadline(), view.status(), view.registeredBy(), view.activatedBy(), view.activatedAt(),
                view.suspendedBy(), view.suspendedAt(), view.suspensionReason(), view.version(), view.createdAt(),
                view.updatedAt(), new CaiRangeResponse.CaiRangeConsumptionResponse(c.total(), c.consumed(), c.remaining(),
                        c.percentConsumed(), c.daysRemaining(), c.consumptionLevel(), c.deadlineLevel(),
                        c.alertLevel()));
    }
}
