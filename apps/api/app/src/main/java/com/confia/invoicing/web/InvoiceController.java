package com.confia.invoicing.web;

import com.confia.invoicing.application.InvoiceSummary;
import com.confia.invoicing.application.IssueInvoice;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.ViewInvoices;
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
 * The three routes of {@code /api/v1/invoicing/invoices} (docs/cortes/invoicing-invoice-issuance.md). The permission each route
 * needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}: {@code
 * invoicing:create} for the issuance and {@code invoicing:read} for the list and the detail. The institution and the person who
 * issues are the ones of the token, never members of a request. The issuance takes the {@code Idempotency-Key} header, stored
 * permanently on the invoice. Nothing is edited or deleted: an invoice is issued, and a correction is a later document.
 * Every fiscal value is PENDING VALIDATION WITH THE ACCOUNTANT (risk R02), and no real document is issued until it is validated.
 */
@RestController
@RequestMapping("/api/v1/invoicing/invoices")
public class InvoiceController {

    private static final String TAG = "invoicing-invoices";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;

    private final IssueInvoice issueInvoice;
    private final ViewInvoices viewInvoices;

    public InvoiceController(IssueInvoice issueInvoice, ViewInvoices viewInvoices) {
        this.issueInvoice = issueInvoice;
        this.viewInvoices = viewInvoices;
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "issueInvoice", tags = TAG, summary = "Issues the invoice of a confirmed payment",
            description = "Takes the next correlative of the active CAI range of the establishment and emission point and stores "
                    + "an immutable invoice with one line per charge the payment was applied to. The Idempotency-Key header is "
                    + "required and stored permanently on the invoice: the same key and the same request answer the invoice "
                    + "that exists, the same key and another request is refused (idempotency-payload-mismatch), and another "
                    + "key for a payment that has an invoice is refused (payment-already-invoiced). Only a confirmed payment is "
                    + "invoiced (payment-not-invoiceable). The receiver is the guardian of the payment or, with none, the "
                    + "billing recipient of the student (invoice-receiver-missing). Every fiscal value is provisional, pending "
                    + "the accountant. Needs the permission invoicing:create.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:create")))
    @ApiResponse(responseCode = "201", description = "The invoice issued, or the one this same request already issued",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:create, or the Origin is missing or "
                    + "not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The payment does not exist in the institution of the token or is out of the reach of the account "
                    + "(resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The payment already has an invoice (payment-already-invoiced), is not confirmed "
                    + "(payment-not-invoiceable), or the range cannot "
                    + "issue: none is active for that point (no-active-cai-range), no numbers are left (cai-range-exhausted) "
                    + "or its deadline passed (cai-range-deadline-passed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "The Idempotency-Key was used for another request (idempotency-payload-mismatch), there is nobody to "
                    + "issue the invoice to (invoice-receiver-missing) or the payment was applied to no charge "
                    + "(payment-nothing-to-invoice)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceResponse issue(
            @Parameter(description = "Unique per intention to issue; 1 to 128 visible characters. Required.")
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "^[!-~]{1,128}$") String idempotencyKey,
            @Valid @RequestBody IssueInvoiceRequest request) {
        return InvoiceMapper.toResponse(issueInvoice.issue(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, request.paymentId(), request.establishmentCode(), request.emissionPointCode()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listInvoices", tags = TAG, summary = "Lists the invoices",
            description = "One page of the invoices of the institution of the token, the newest first, optionally of one "
                    + "payment. A cashier sees only the invoices of the payments it registered; accounting and the Super "
                    + "Administrator see all. Needs the permission invoicing:read. page counts from 0, size defaults to 50 and is at most "
                    + "200, sort is issuedAt optionally followed by ,asc or ,desc.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "One page of the invoices",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoicePageResponse.class)))
    @ApiResponse(responseCode = "400", description = "A parameter is out of range or the sort field is not allowed (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoicePageResponse list(
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size,
            @Parameter(description = "issuedAt, optionally followed by ,asc or ,desc (newest first when absent)")
            @RequestParam(name = "sort", required = false) @Size(max = 40) String sort,
            @Parameter(description = "Only the invoices issued for this payment")
            @RequestParam(name = "paymentId", required = false) UUID paymentId) {
        Page<InvoiceSummary> result = viewInvoices.list(RequestContext.actor(), RequestContext.requestId(), page, size, sort,
                paymentId);
        return new InvoicePageResponse(result.items().stream().map(InvoiceMapper::toSummary).toList(), result.total(),
                result.page(), result.size());
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getInvoice", tags = TAG, summary = "Reads an invoice",
            description = "The invoice with its issuer, receiver, lines, totals and the hash of its content. The RTN of the "
                    + "receiver is never returned. The invoice of a payment another cashier registered is absent for a cashier "
                    + "(resource-not-found). Needs the permission invoicing:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "The invoice",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = InvoiceResponse.class)))
    @ApiResponse(responseCode = "400", description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The invoice does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public InvoiceResponse get(@PathVariable("id") UUID id) {
        return InvoiceMapper.toResponse(viewInvoices.get(RequestContext.actor(), RequestContext.requestId(), id));
    }
}
