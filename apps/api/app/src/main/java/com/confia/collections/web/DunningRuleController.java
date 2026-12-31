package com.confia.collections.web;

import com.confia.collections.application.DunningRuleView;
import com.confia.collections.application.LateFeeSimulationView;
import com.confia.collections.application.ManageDunningRules;
import com.confia.collections.application.Page;
import com.confia.collections.application.SimulateLateFees;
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
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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
 * The routes of {@code /api/v1/collections} for the late-fee rules and their simulation (docs/cortes/collections-dunning-rules.md).
 * The permission each route needs is decided before the controller runs, by the permission decider over {@code
 * PermissionedEndpoints}: {@code collections:read} for the list, the detail and the simulation, {@code collections:configure} for the
 * registration and the discard, and {@code collections:approve} for the activation (a person other than the registrant). The
 * institution and the actor are the ones of the token, never members of a request, and nothing is edited or deleted: a rule is
 * registered, activated by another person, closed when another takes over, or discarded while pending. A configuration write takes
 * no {@code Idempotency-Key} (the precedent of the CAI ranges): it moves no money, and repeating it is refused by the status. The
 * simulation applies no late fee and posts nothing to the ledger.
 */
@RestController
@RequestMapping("/api/v1/collections")
public class DunningRuleController {

    private static final String TAG = "collections-dunning-rules";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String PROBLEM_DETAIL_REF = "#/components/schemas/" + ContractSchemas.PROBLEM_DETAIL;

    private final ManageDunningRules rules;
    private final SimulateLateFees simulation;

    public DunningRuleController(ManageDunningRules rules, SimulateLateFees simulation) {
        this.rules = rules;
        this.simulation = simulation;
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/dunning-rules", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listDunningRules", tags = TAG, summary = "Lists the late-fee rules",
            description = "One page of the late-fee rules of the institution of the token, newest start first, optionally filtered by status. Needs the permission collections:read. page counts from 0, size defaults to 50 and is at most 200, sort is validFrom or createdAt optionally followed by ,asc or ,desc.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "collections:read")))
    @ApiResponse(responseCode = "200", description = "One page of the rules",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = DunningRulePageResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "A parameter is out of range, or the sort field or the status is not allowed (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold collections:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500",
            description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public DunningRulePageResponse list(
            @Parameter(description = "Page, counted from 0")
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Rows per page, 1 to 200; 50 when absent")
            @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(200) int size,
            @Parameter(description = "Field of validFrom or createdAt, optionally followed by ,asc or ,desc")
            @RequestParam(name = "sort", required = false) @Size(max = 40) String sort,
            @Parameter(description = "Only the rules in this status",
                    schema = @Schema(allowableValues = {"pending", "active", "closed", "discarded"}))
            @RequestParam(name = "status", required = false)
            @Pattern(regexp = "^(pending|active|closed|discarded)$") String status) {
        Page<DunningRuleView> result = rules.list(RequestContext.actor(), RequestContext.requestId(), page, size, sort, status);
        return new DunningRulePageResponse(result.items().stream().map(DunningRuleController::toResponse).toList(),
                result.total(), result.page(), result.size());
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/dunning-rules", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "registerDunningRule", tags = TAG, summary = "Registers a late-fee rule",
            description = "Registers the terms of the late-fee rule, as pending; another person with collections:approve activates it. The terms can never be edited: to change one, register another rule. The rule applies no fee to the ledger. Needs the permission collections:configure.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "collections:configure")))
    @ApiResponse(responseCode = "201", description = "The rule registered, pending",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = DunningRuleResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The body is not valid: a type that does not match its fee, a value out of range, a start before today, a fee in another currency than the cap, an unknown scholarship (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold collections:configure, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500",
            description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public DunningRuleResponse register(@Valid @RequestBody RegisterDunningRuleRequest request) {
        return toResponse(rules.register(RequestContext.actor(), RequestContext.requestId(), request.graceDays().intValue(),
                request.feeType(), moneyOf(request.fixedFee()), request.percentage(), moneyOf(request.cap()),
                request.exemptScholarshipIds() == null ? List.of() : request.exemptScholarshipIds(), request.validFrom()));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/dunning-rules/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getDunningRule", tags = TAG, summary = "Reads a late-fee rule",
            description = "The rule with its exempt scholarships. Needs the permission collections:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "collections:read")))
    @ApiResponse(responseCode = "200", description = "The rule",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = DunningRuleResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold collections:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The rule does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500",
            description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public DunningRuleResponse get(@PathVariable("id") UUID id) {
        return toResponse(rules.get(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/dunning-rules/{id}/activation", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "activateDunningRule", tags = TAG, summary = "Activates a pending late-fee rule",
            description = "Activates a pending rule. It takes no body. The person who registered the rule cannot activate it (self-approval-forbidden); a rule that starts before today in Honduras cannot be activated (dunning-rule-start-passed); the rule in force, if any, is closed the day before this one starts, so this one must start after it (dunning-rule-start-not-after-active). At most one rule is active. Needs the permission collections:approve.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "collections:approve")))
    @ApiResponse(responseCode = "200", description = "The rule, active",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = DunningRuleResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold collections:approve, it is the one that registered the rule (self-approval-forbidden), or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The rule does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The rule is not pending (invalid-dunning-rule-state), it starts before today (dunning-rule-start-passed), it does not start after the rule in force (dunning-rule-start-not-after-active), or another rule became active first (dunning-rule-active-exists)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500",
            description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public DunningRuleResponse activate(@PathVariable("id") UUID id) {
        return toResponse(rules.activate(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-write")
    @RateLimited(policy = "admin-write-account", key = RateLimitKey.ACCOUNT)
    @PostMapping(path = "/dunning-rules/{id}/discard", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "discardDunningRule", tags = TAG, summary = "Discards a pending late-fee rule",
            description = "Discards a pending rule that is not wanted. It takes no body, and there is no way back. Needs the permission collections:configure.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "collections:configure")))
    @ApiResponse(responseCode = "200", description = "The rule, discarded",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = DunningRuleResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "The identifier is not valid (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold collections:configure, or the Origin is missing or not allowed (forbidden, csrf-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The rule does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "The rule is not pending (invalid-dunning-rule-state)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500",
            description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public DunningRuleResponse discard(@PathVariable("id") UUID id) {
        return toResponse(rules.discard(RequestContext.actor(), RequestContext.requestId(), id));
    }

    @RateLimited(policy = "admin-read")
    @RateLimited(policy = "admin-read-account", key = RateLimitKey.ACCOUNT)
    @GetMapping(path = "/dunning-simulation", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "simulateLateFees", tags = TAG, summary = "Simulates the late fee of a student",
            description = "Applies the rule in force (or the pending rule named by ruleId) to the overdue charges of one student at the cutoff day, and answers one line per charge with every step: pending balance, days late, the day the grace ends, the fee before the cap, whether the cap held it back, and the fee rounded once to cents. The cutoff day is today in Honduras when absent and is never before today, because the balance is the one pending now. It applies no fee, posts nothing to the ledger and computes no tax; it does write one audit entry, because it reads the finances of a student. Needs the permission collections:read.",
            security = @SecurityRequirement(name = ContractSchemas.BEARER_AUTH),
            extensions = @Extension(properties =
                    @ExtensionProperty(name = "x-required-permission", value = "collections:read")))
    @ApiResponse(responseCode = "200", description = "The simulation",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = LateFeeSimulationResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "A parameter is not valid, or the cutoff day is before today or after 2100-12-31 (validation-failed)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "401",
            description = "No credential (authentication-required), or a credential that cannot be accepted (token-expired, token-invalid)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "403",
            description = "The account does not hold collections:read (forbidden)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "404",
            description = "The student or the named rule does not exist in the institution of the token (resource-not-found)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "409",
            description = "No rule is in force and none was named (no-active-dunning-rule), or the named rule is closed or discarded (invalid-dunning-rule-state)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    @ApiResponse(responseCode = "500",
            description = "Unexpected failure (internal-error)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    public LateFeeSimulationResponse simulate(
            @Parameter(description = "The student whose overdue charges are simulated", required = true)
            @RequestParam(name = "studentId") @NotNull UUID studentId,
            @Parameter(description = "The cutoff day, YYYY-MM-DD without a time: today in Honduras when absent, never before today",
                    schema = @Schema(type = "string", format = "date"))
            @RequestParam(name = "cutoffDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate cutoffDate,
            @Parameter(description = "A pending rule to simulate; the rule in force when absent")
            @RequestParam(name = "ruleId", required = false) UUID ruleId) {
        return toResponse(simulation.simulate(RequestContext.actor(), RequestContext.requestId(), studentId, cutoffDate, ruleId));
    }

    private static com.confia.collections.application.ManageDunningRules.MoneyText moneyOf(CollectionsMoneyRequest money) {
        return money == null ? null : new com.confia.collections.application.ManageDunningRules.MoneyText(money.amount(), money.currency());
    }

    private static DunningRuleResponse toResponse(DunningRuleView view) {
        return new DunningRuleResponse(view.id(), view.graceDays(), view.feeType(), CollectionsMoney.of(view.fixedFee()),
                view.percentage(), CollectionsMoney.of(view.cap()), view.currency(),
                view.exemptScholarships().stream()
                        .map(scholarship -> new DunningRuleResponse.ExemptScholarshipResponse(scholarship.id(), scholarship.code()))
                        .toList(),
                view.validFrom(), view.validTo(), view.status(), view.registeredBy(), view.activatedBy(), view.activatedAt(),
                view.closedAt(), view.discardedBy(), view.discardedAt(), view.version(), view.createdAt(), view.updatedAt());
    }

    private static LateFeeSimulationResponse toResponse(LateFeeSimulationView view) {
        return new LateFeeSimulationResponse(view.studentId(), view.ruleId(), view.ruleStatus(), view.cutoff(), view.currency(),
                view.graceDays(), view.feeType(), CollectionsMoney.of(view.fixedFee()), view.percentage(),
                CollectionsMoney.of(view.cap()),
                view.lines().stream().map(line -> new LateFeeSimulationResponse.Line(line.chargeId(), line.conceptCode(),
                        line.dueOn(), CollectionsMoney.of(line.base()), line.daysLate(), line.graceEndsOn(), line.status(),
                        CollectionsExactMoney.of(line.rawFee()), CollectionsMoney.of(line.cap()), line.capApplied(),
                        CollectionsMoney.of(line.fee()),
                        line.exemptedBy().stream()
                                .map(scholarship -> new LateFeeSimulationResponse.ExemptScholarshipResponse(scholarship.id(),
                                        scholarship.code()))
                                .toList())).toList(),
                CollectionsMoney.of(view.totalFee()));
    }
}
