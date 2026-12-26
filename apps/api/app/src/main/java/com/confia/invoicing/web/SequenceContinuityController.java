package com.confia.invoicing.web;

import com.confia.invoicing.application.ViewSequenceContinuity;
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
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The two routes of the fiscal sequence continuity report (docs/cortes/invoicing-sequence-continuity.md): {@code GET
 * /api/v1/invoicing/sequence-continuity} lists the CAI ranges with their figures and {@code GET
 * /api/v1/invoicing/sequence-continuity/{id}} reads one with its gaps and its voided numbers. Both need {@code reporting:read} AND
 * {@code invoicing:export}, decided before the controller runs by the permission decider over {@code PermissionedEndpoints}. The
 * scope is the whole institution of the token, isolated by row-level security; a range of another institution is absent. It only
 * reads and shows no personal data. Every value is PENDING VALIDATION WITH THE ACCOUNTANT (risk R02).
 */
@RestController
@RequestMapping("/api/v1/invoicing/sequence-continuity")
public class SequenceContinuityController {

    private static final String TAG = "invoicing-sequence-continuity";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String UNAUTHENTICATED = "No credential (authentication-required), or a credential that cannot be "
            + "accepted (token-expired, token-invalid)";

    private final ViewSequenceContinuity continuity;

    public SequenceContinuityController(ViewSequenceContinuity continuity) {
        this.continuity = continuity;
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listSequenceContinuity", tags = TAG, summary = "Lists the continuity of the CAI ranges",
            description = "One page of the CAI ranges of the institution of the token, one row per range, with the figures that prove "
                    + "the numbering has no unjustified gap: documents issued, in force and voided, voided numbers backed by an "
                    + "approved decision, numbers consumed without a document, the unjustified gaps (zero is expected) and the numbers "
                    + "not used of a suspended, expired or exhausted range, reported apart. Optionally filtered by the type of "
                    + "document and by the status the range shows. Needs the permissions reporting:read and invoicing:export. page "
                    + "counts from 0, size defaults to 50 and is at most 200, sort is a field of establishmentCode (establishment, "
                    + "emission point, type, first number: the default), rangeFrom, authorizedOn or issuanceDeadline optionally "
                    + "followed by ,asc or ,desc. Read only; every value is provisional, pending the accountant.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = {
                    @ExtensionProperty(name = "x-required-permission", value = "reporting:read"),
                    @ExtensionProperty(name = "x-also-required-permissions", value = "[\"invoicing:export\"]", parseValue = true)}))
    @ApiResponse(responseCode = "200", description = "One page of the continuity of the CAI ranges",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = RangeContinuityPageResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "A parameter is out of range, or the sort field, the type or the status is not allowed (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold both reporting:read and invoicing:export (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public RangeContinuityPageResponse list(
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size,
            @Parameter(description = "Field of establishmentCode, rangeFrom, authorizedOn or issuanceDeadline, optionally followed by "
                    + ",asc or ,desc")
            @RequestParam(name = "sort", required = false) @Size(max = 40) String sort,
            @Parameter(description = "Only the ranges of this type of document",
                    schema = @Schema(allowableValues = {"invoice", "credit_note", "debit_note", "receipt"}))
            @RequestParam(name = "documentType", required = false)
            @Pattern(regexp = "^(invoice|credit_note|debit_note|receipt)$") String documentType,
            @Parameter(description = "Only the ranges that show this status",
                    schema = @Schema(allowableValues = {"pending", "active", "exhausted", "expired", "suspended"}))
            @RequestParam(name = "status", required = false)
            @Pattern(regexp = "^(pending|active|exhausted|expired|suspended)$") String status) {
        return SequenceContinuityMapper.toResponse(continuity.list(RequestContext.actor(), RequestContext.requestId(), page, size,
                sort, documentType, status));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getSequenceContinuity", tags = TAG, summary = "Reads the continuity of one CAI range",
            description = "The figures of one range with the runs of consumed numbers that have no document (at most 200 intervals; the "
                    + "figures stay exact and gapIntervalsTruncated says if there are more) and one page of its voided numbers, each "
                    + "with the approved decision that backs it: who decided, when, and the code of the reason, never its text. Needs "
                    + "the permissions reporting:read and invoicing:export. page and size page the voided numbers (size at most 200, 50 "
                    + "when absent); sort is sequenceNumber optionally followed by ,asc or ,desc. Read only; every value is "
                    + "provisional, pending the accountant.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = {
                    @ExtensionProperty(name = "x-required-permission", value = "reporting:read"),
                    @ExtensionProperty(name = "x-also-required-permissions", value = "[\"invoicing:export\"]", parseValue = true)}))
    @ApiResponse(responseCode = "200", description = "The continuity of the CAI range",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = SequenceContinuityDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "The identifier or a parameter is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold both reporting:read and invoicing:export (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The range does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public SequenceContinuityDetailResponse get(@PathVariable("id") UUID id,
            @Parameter(description = "Page of the voided numbers, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Voided numbers per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size,
            @Parameter(description = "sequenceNumber, optionally followed by ,asc or ,desc")
            @RequestParam(name = "sort", required = false) @Size(max = 40) String sort) {
        return SequenceContinuityMapper.toResponse(continuity.get(RequestContext.actor(), RequestContext.requestId(), id, page, size,
                sort));
    }
}
