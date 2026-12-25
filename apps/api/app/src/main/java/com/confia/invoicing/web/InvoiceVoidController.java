package com.confia.invoicing.web;

import com.confia.invoicing.application.DecideInvoiceVoid;
import com.confia.invoicing.application.InvoiceVoidRequestView;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.RequestInvoiceVoid;
import com.confia.invoicing.application.ViewInvoiceVoidRequests;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The five routes of the void of an invoice of {@code invoicing} (docs/cortes/invoicing-invoice-voids.md): {@code POST
 * /api/v1/invoicing/invoices/{id}/void-requests} asks for it, {@code POST /api/v1/invoicing/void-requests/{id}/approval} and {@code
 * .../rejection} decide it, and {@code GET /api/v1/invoicing/void-requests} and {@code GET /api/v1/invoicing/void-requests/{id}} read.
 * The permission each route needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}:
 * {@code invoicing:request-void} or {@code invoicing:void} to ask (the cashier, accounting and the Super Administrator), {@code
 * invoicing:void} to decide (accounting and the Super Administrator) and {@code invoicing:read} to read. The institution and the person
 * who acts are the ones of the token, never members of a request. The three writes take the {@code Idempotency-Key} header, stored
 * permanently on the request or on the decision. Nothing is edited or deleted: a void is asked, then decided by another person, and the
 * invoice keeps its number. Voiding posts nothing to the ledger. Every value is PENDING VALIDATION WITH THE ACCOUNTANT (risk R02), and no
 * real invoice is voided until it is validated.
 */
@RestController
@RequestMapping("/api/v1/invoicing")
public class InvoiceVoidController {

    private static final String TAG = "invoicing-invoice-voids";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;
    private static final String UNAUTHENTICATED = "No credential (authentication-required), or a credential that cannot be "
            + "accepted (token-expired, token-invalid)";
    private static final String KEY_DESCRIPTION = "Unique per intention; 1 to 128 visible characters. Required.";

    private final RequestInvoiceVoid requestInvoiceVoid;
    private final DecideInvoiceVoid decideInvoiceVoid;
    private final ViewInvoiceVoidRequests viewVoidRequests;

    public InvoiceVoidController(RequestInvoiceVoid requestInvoiceVoid, DecideInvoiceVoid decideInvoiceVoid,
            ViewInvoiceVoidRequests viewVoidRequests) {
        this.requestInvoiceVoid = requestInvoiceVoid;
        this.decideInvoiceVoid = decideInvoiceVoid;
        this.viewVoidRequests = viewVoidRequests;
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/invoices/{id}/void-requests", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "requestInvoiceVoid", tags = TAG, summary = "Requests the void of an invoice",
            description = "Asks to void an issued invoice, with a reason of the provisional catalog and a text of 20 to 500 characters. "
                    + "Only an issued invoice without credit notes is voided, and only on the calendar day of Honduras it was issued "
                    + "(a later correction is a credit note). Nothing changes in the invoice or in the ledger until ANOTHER person, who "
                    + "did not issue the invoice either, approves the request within 72 hours. One request waits at a time per invoice. "
                    + "The Idempotency-Key header is required and stored permanently on the request: the same key and the same body "
                    + "answer the same request, the same key with another body answers 422 idempotency-payload-mismatch. Every value is "
                    + "provisional, pending the accountant. Needs the permission invoicing:request-void or invoicing:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties = {
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:request-void"),
                    @ExtensionProperty(name = "x-or-required-permissions", value = "[\"invoicing:void\"]", parseValue = true)}))
    @ApiResponse(responseCode = "201", description = "The pending request, or the request this same call already made",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceVoidRequestResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account holds neither invoicing:request-void nor invoicing:void, or the Origin is missing or not "
                    + "allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The invoice does not exist in the institution of the token or is out of the reach of the account "
                    + "(resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The invoice is already voided (fiscal-document-already-voided), credited or with credit notes "
                    + "(invoice-has-credit-notes), its Honduras day has passed (invoice-void-window-closed) or another request of it "
                    + "is pending (invoice-void-request-pending)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The text of the reason is not valid (invoice-void-reason-invalid) or the Idempotency-Key was used for "
                    + "another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceVoidRequestResponse request(
            @Parameter(description = "The invoice to void") @PathVariable("id") UUID invoiceId,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "^[!-~]{1,128}$") String idempotencyKey,
            @Valid @RequestBody RequestInvoiceVoidRequest body) {
        return InvoiceMapper.toResponse(requestInvoiceVoid.request(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, invoiceId, body.reason(), body.reasonText()));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/void-requests/{id}/approval", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "approveInvoiceVoid", tags = TAG, summary = "Approves the void of an invoice",
            description = "Approves a pending request within 72 hours of the request: the invoice becomes voided, in one transaction, "
                    + "and keeps its number, which is never reused. Nothing is posted to the ledger. The payment of the invoice can "
                    + "then be invoiced again or reversed. It takes no body. The person who issued the invoice and the person who "
                    + "asked cannot approve it (invoice-void-issuer-cannot-decide, invoice-void-requester-cannot-decide), and the "
                    + "approval is on the same Honduras day of the issuance. The Idempotency-Key header is required and stored "
                    + "permanently on the decision: the same key answers the same approval, the same key with another request "
                    + "answers 422 idempotency-payload-mismatch. Needs the permission invoicing:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:void")))
    @ApiResponse(responseCode = "200", description = "The approved request, or the request this same call already approved",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceVoidRequestResponse.class)))
    @ApiResponse(responseCode = "400", description = "The Idempotency-Key is not valid (idempotency-key-missing, validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:void, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the account issued the invoice or made the request (invoice-void-issuer-cannot-decide, "
                    + "invoice-void-requester-cannot-decide)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The request was already decided (invoice-void-request-already-decided), expired "
                    + "(invoice-void-request-expired), the invoice is already voided (fiscal-document-already-voided), has credit notes "
                    + "(invoice-has-credit-notes) or its Honduras day has passed (invoice-void-window-closed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceVoidRequestResponse approve(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "^[!-~]{1,128}$") String idempotencyKey) {
        return InvoiceMapper.toResponse(decideInvoiceVoid.approve(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/void-requests/{id}/rejection", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "rejectInvoiceVoid", tags = TAG, summary = "Rejects the void of an invoice",
            description = "Rejects a pending request within 72 hours of the request: the invoice stays as it is. It takes no body. The "
                    + "person who issued the invoice and the person who asked cannot reject it. The Idempotency-Key header is "
                    + "required and stored permanently on the decision. Needs the permission invoicing:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:void")))
    @ApiResponse(responseCode = "200", description = "The rejected request, or the request this same call already rejected",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceVoidRequestResponse.class)))
    @ApiResponse(responseCode = "400", description = "The Idempotency-Key is not valid (idempotency-key-missing, validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:void, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the account issued the invoice or made the request (invoice-void-issuer-cannot-decide, "
                    + "invoice-void-requester-cannot-decide)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The request was already decided (invoice-void-request-already-decided) or expired "
                    + "(invoice-void-request-expired)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceVoidRequestResponse reject(@PathVariable("id") UUID id,
            @Parameter(required = true, description = KEY_DESCRIPTION)
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "^[!-~]{1,128}$") String idempotencyKey) {
        return InvoiceMapper.toResponse(decideInvoiceVoid.reject(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, id));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/void-requests", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listInvoiceVoidRequests", tags = TAG, summary = "Lists the requests to void an invoice",
            description = "One page of the requests, the newest first, optionally of one derived status (a request nobody decided is "
                    + "EXPIRED after 72 hours) or of one invoice. A cashier sees only the requests about the invoices of the payments "
                    + "it registered. page counts from 0, size defaults to 50 and is at most 200, sort is requestedAt optionally "
                    + "followed by ,asc or ,desc. Needs the permission invoicing:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "One page of the requests",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceVoidRequestPageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range or the sort field is not allowed (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceVoidRequestPageResponse list(
            @Parameter(description = "Only requests with this derived status; the values are uppercase and exact: PENDING, APPROVED, "
                    + "REJECTED or EXPIRED")
            @RequestParam(name = "status", required = false) @Pattern(regexp = "^(PENDING|APPROVED|REJECTED|EXPIRED)$") String status,
            @Parameter(description = "Only the requests about this invoice")
            @RequestParam(name = "invoiceId", required = false) UUID invoiceId,
            @Parameter(description = "requestedAt, optionally followed by ,asc or ,desc (newest first when absent)")
            @RequestParam(name = "sort", required = false) @Size(max = 40) String sort,
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size) {
        Page<InvoiceVoidRequestView> result = viewVoidRequests.list(RequestContext.actor(), RequestContext.requestId(), page, size,
                sort, status, invoiceId);
        return new InvoiceVoidRequestPageResponse(result.items().stream().map(InvoiceMapper::toResponse).toList(), result.total(),
                result.page(), result.size());
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/void-requests/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getInvoiceVoidRequest", tags = TAG, summary = "Reads a request to void an invoice",
            description = "The request with its derived status and its decision, when it has one. The request about the invoice of a "
                    + "payment another cashier registered is absent for a cashier (resource-not-found). Needs the permission "
                    + "invoicing:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "The request",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceVoidRequestResponse.class)))
    @ApiResponse(responseCode = "400", description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401", description = UNAUTHENTICATED,
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The request does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceVoidRequestResponse get(@PathVariable("id") UUID id) {
        return InvoiceMapper.toResponse(viewVoidRequests.get(RequestContext.actor(), RequestContext.requestId(), id));
    }
}
