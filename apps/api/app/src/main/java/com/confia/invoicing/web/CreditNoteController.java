package com.confia.invoicing.web;

import com.confia.invoicing.application.IssueCreditNote;
import com.confia.invoicing.application.ViewCreditNotes;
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
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The two routes of the credit notes of {@code invoicing} (docs/cortes/invoicing-credit-notes.md): {@code POST
 * /api/v1/invoicing/invoices/{id}/credit-notes} issues one and {@code GET /api/v1/invoicing/credit-notes/{id}} reads it. The permission
 * each route needs is decided before the controller runs, by the permission decider over {@code PermissionedEndpoints}: {@code
 * invoicing:void} for the issuance (accounting and the Super Administrator) and {@code invoicing:read} for the read. The institution and
 * the person who issues are the ones of the token, never members of a request. The issuance takes the {@code Idempotency-Key} header,
 * stored permanently on the note. Nothing is edited or deleted: a credit note is issued, and a correction of it is not a thing; the
 * credit it leaves is applied, transferred or refunded by the flows that exist. Every fiscal value is PENDING VALIDATION WITH THE
 * ACCOUNTANT (risk R02), and no real note is issued until it is validated.
 */
@RestController
@RequestMapping("/api/v1/invoicing")
public class CreditNoteController {

    private static final String TAG = "invoicing-credit-notes";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;

    private final IssueCreditNote issueCreditNote;
    private final ViewCreditNotes viewCreditNotes;

    public CreditNoteController(IssueCreditNote issueCreditNote, ViewCreditNotes viewCreditNotes) {
        this.issueCreditNote = issueCreditNote;
        this.viewCreditNotes = viewCreditNotes;
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/invoices/{id}/credit-notes", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "issueCreditNote", tags = TAG, summary = "Issues a credit note of an invoice",
            description = "Credits, in whole or in part and line by line, an issued or already credited invoice with a new immutable "
                    + "document that takes the next correlative of the active credit-note range of the invoice's establishment and "
                    + "emission point. In one transaction it also posts a CREDIT_NOTE transaction in the ledger, built from the "
                    + "accounts the credited charges used when they accrued, and leaves the credited total as credit of the student "
                    + "(a credit row of source credit note that the credit flows can apply, transfer or refund). A line credits an "
                    + "amount above zero and at most what the earlier notes left of it (credit-note-exceeds-uncredited); the one "
                    + "who issued the invoice cannot credit it (credit-note-same-actor); the reason 'other' needs a text "
                    + "(credit-note-reason-required). The Idempotency-Key header is required and stored permanently on the note: the "
                    + "same key and the same request answer the note that exists, the same key and another request is refused "
                    + "(idempotency-payload-mismatch). Every fiscal value is provisional, pending the accountant. Needs the "
                    + "permission invoicing:void.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:void")))
    @ApiResponse(responseCode = "201", description = "The credit note issued, or the one this same request already issued",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CreditNoteResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body or the Idempotency-Key is not valid (validation-failed, idempotency-key-missing)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold invoicing:void, the Origin is missing or not allowed (forbidden, csrf-invalid), "
                    + "or the account issued the invoice (credit-note-same-actor)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The invoice does not exist in the institution of the token or is out of the reach of the account "
                    + "(resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The invoice was voided (credit-note-invoice-voided), the charges would be credited above their ledger "
                    + "posting (credit-note-exceeds-charge-posting), they are not the student's of the payment "
                    + "(credit-note-students-differ), or the range cannot issue: none is active for that point "
                    + "(no-active-cai-range), no numbers are left (cai-range-exhausted) or its deadline passed "
                    + "(cai-range-deadline-passed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "422",
            description = "A line asks for more than what is left of it (credit-note-exceeds-uncredited), the reason other has no "
                    + "text (credit-note-reason-required), a line or an amount is not valid for the invoice "
                    + "(invalid-fiscal-document), or the Idempotency-Key was used for another request "
                    + "(idempotency-payload-mismatch)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditNoteResponse issue(
            @Parameter(description = "The invoice to credit") @PathVariable("id") UUID invoiceId,
            @Parameter(description = "Unique per intention to issue; 1 to 128 visible characters. Required.")
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "^[!-~]{1,128}$") String idempotencyKey,
            @Valid @RequestBody IssueCreditNoteRequest request) {
        List<IssueCreditNote.LineRequest> lines = request.lines().stream().map(line -> new IssueCreditNote.LineRequest(
                Math.toIntExact(line.lineNumber()), line.amount().amount(), line.amount().currency())).toList();
        return InvoiceMapper.toResponse(issueCreditNote.issue(RequestContext.actor(), RequestContext.requestId(),
                idempotencyKey, new IssueCreditNote.Command(invoiceId, lines, request.reason(), request.reasonText())));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/credit-notes/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getCreditNote", tags = TAG, summary = "Reads a credit note",
            description = "The credit note with its issuer, receiver, the invoice it corrects, its reason, lines, totals and the hash "
                    + "of its content. The RTN of the receiver is never returned. The note of a payment another cashier registered "
                    + "is absent for a cashier (resource-not-found). Needs the permission invoicing:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "invoicing:read")))
    @ApiResponse(responseCode = "200", description = "The credit note",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CreditNoteResponse.class)))
    @ApiResponse(responseCode = "400", description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be "
                    + "accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403", description = "The account does not hold invoicing:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The credit note does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500", description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public CreditNoteResponse get(@PathVariable("id") UUID id) {
        return InvoiceMapper.toResponse(viewCreditNotes.get(RequestContext.actor(), RequestContext.requestId(), id));
    }
}
