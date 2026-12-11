package com.confia.payments.web;

import com.confia.payments.application.ApplyStudentCredit;
import com.confia.payments.application.CreditApplicationRepository;
import com.confia.payments.application.CreditViews.CreditApplicationView;
import com.confia.payments.application.ListCreditApplications;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.ViewStudentCredit;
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
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The routes of the credit balance of a student under {@code /api/v1/payments} (docs/cortes/payments-credit-apply.md): the credit
 * that can be applied with a preview of the charges that would receive it, the application itself, and the history. The permission
 * each route needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}: {@code
 * payments:read} for the two reads and {@code payments:create} for the application. The institution is the one of the token, never a
 * member of a request; a student of another institution looks the same as one that does not exist (404). Every amount is rounded by
 * the server.
 */
@RestController
@RequestMapping("/api/v1/payments")
public class CreditApplicationController {

    private static final String TAG = "payments";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String KEY_DESCRIPTION = "1 to 128 visible characters, unique per request";
    private static final String UNAUTHENTICATED = "No credential (authentication-required), or a credential that cannot be accepted "
            + "(token-expired, token-invalid)";

    private final ViewStudentCredit viewCredit;
    private final ApplyStudentCredit applyCredit;
    private final ListCreditApplications listApplications;

    public CreditApplicationController(ViewStudentCredit viewCredit, ApplyStudentCredit applyCredit,
            ListCreditApplications listApplications) {
        this.viewCredit = viewCredit;
        this.applyCredit = applyCredit;
        this.listApplications = listApplications;
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/credit", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getStudentCredit", tags = TAG, summary = "Gets the credit balance of a student that can be applied",
            description = "The credit balance per currency: what the confirmed payments of the student left after their allocations, "
                    + "how much of it the open charges can receive now and which payment would pay which charge, oldest payment "
                    + "first and the charges in the order of a registration. Only the currencies in which the student has credit "
                    + "are listed. It is a picture of one moment: the application computes the plan again under the lock. Needs the "
                    + "permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "The credit balance",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CreditResponse.class)))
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
    public CreditResponse credit(
            @Parameter(required = true, description = "The student whose credit is read")
            @RequestParam(name = "studentId") UUID studentId) {
        return CreditResponse.of(viewCredit.view(RequestContext.actor(), RequestContext.requestId(), studentId));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/credit-applications", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "applyStudentCredit", tags = TAG, summary = "Applies the credit balance of a student to its open charges",
            description = "Applies the credit of one currency to the open charges of the same student: the oldest payment first, the "
                    + "charges in the order of a registration (due date, start of the period, concept), as much as fits; what does "
                    + "not fit stays as credit. Nothing is posted in the ledger, because the credit is already the negative balance "
                    + "of the student receivable; the allocations are written, the application is recorded and audited, all in one "
                    + "transaction under the lock of the student account. The Idempotency-Key header is required and stored "
                    + "permanently on the application: the same key and the same body answer the same application, the same key "
                    + "with another body answers 422 idempotency-payload-mismatch. Needs the permission payments:create.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:create")))
    @ApiResponse(responseCode = "201", description = "The application (or the application the key already produced)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CreditApplicationResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold payments:create, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The student does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The student has no credit in that currency or no open charge to receive it (nothing-to-apply), or the "
                    + "Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditApplicationResponse apply(
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ApplyCreditRequest body) {
        return CreditApplicationResponse.of(applyCredit.apply(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, body.studentId(), body.currency()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/credit-applications", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listCreditApplications", tags = TAG, summary = "Lists the applications of the credit balance of a student",
            description = "One page of the applications of the student, each with who applied it, when and the payment and charge "
                    + "pairs it created, sorted by appliedAt or amount (sort=field or field,asc|desc; appliedAt descending by "
                    + "default). page counts from 0, size defaults to 50 and is at most 200. Needs the permission payments:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = @ExtensionProperty(name = "x-required-permission", value = "payments:read")))
    @ApiResponse(responseCode = "200", description = "One page of applications",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CreditApplicationPageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold payments:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404", description = "The student does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditApplicationPageResponse list(
            @Parameter(required = true, description = "The student whose applications are listed")
            @RequestParam(name = "studentId") UUID studentId,
            @Parameter(description = "appliedAt or amount, with ,asc or ,desc; appliedAt,desc when absent")
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        PageRequest request = PageRequest.of(page, size, sort, CreditApplicationRepository.SORT_FIELDS, "appliedAt", false);
        Page<CreditApplicationView> result = listApplications.list(RequestContext.actor(), RequestContext.requestId(), studentId,
                request);
        return new CreditApplicationPageResponse(result.items().stream().map(CreditApplicationResponse::of).toList(),
                result.total(), result.page(), result.size());
    }
}
