package com.confia.shared.web.problem;

import java.net.URI;
import java.util.Optional;

/**
 * The stable error codes of the web edge and the HTTP status each one carries (web-edge-foundations
 * design.md, decision 8; ADR-0019). A code is published to clients and never renamed, and a code
 * cannot repeat because this is an enum.
 *
 * <p>This change owns only the codes its own producers can emit: the security chain's uniform
 * denials ({@link #AUTHENTICATION_REQUIRED} and {@link #FORBIDDEN}), the firewall's rejection and
 * the translator's validation failures ({@link #VALIDATION_FAILED}), the translator's
 * {@link #RESOURCE_NOT_FOUND} (a file that does not exist under a documentation prefix) and
 * {@link #UNSUPPORTED_MEDIA_TYPE}, and the last resort ({@link #INTERNAL_ERROR}). {@link
 * #METHOD_NOT_ALLOWED} is the one answer to {@code TRACE}, which the container refuses before any
 * filter runs (task 2.2; design.md, decision 8, dated note). The rate limiter at the edge owns
 * {@link #TOO_MANY_REQUESTS} (a client over its limit) and {@link #CAPACITY_EXCEEDED} (a server
 * with no room to count another client, or to serve one more waiting request); the second never
 * says who or what caused it (task 3.2; design.md, decision 17). The HTTP edge of idempotency
 * owns {@link #IDEMPOTENCY_KEY_MISSING} (a write with no usable key), {@link #IDEMPOTENCY_CONFLICT}
 * (the same key still in flight after the bounded wait) and {@link #IDEMPOTENCY_PAYLOAD_MISMATCH}
 * (the same key with another payload); the first is raised by the interceptor, the other two are
 * the codes of the domain exceptions of {@code IdempotentExecutor}, which the one translator
 * answers from the catalog (task 5.1; design.md, decision 19). The bearer filter of the administrative
 * chain owns {@link #TOKEN_INVALID} (a credential that is present and not good, including a session
 * that is over) and {@link #TOKEN_EXPIRED} (an intact token whose time has passed), and the
 * {@code WWW-Authenticate} challenge of each {@code 401} follows from its code
 * (session-tokens-and-web-layer design.md, decision 5). The login endpoint owns
 * {@link #AUTHENTICATION_FAILED} (credentials that were not accepted, the same for an account that
 * exists and one that does not; session-endpoints-cookie-and-csrf design.md, decision 18). The
 * second-factor endpoints own {@link #SECOND_FACTOR_INVALID} (a proof that was not accepted, with no
 * word about why) and {@link #MFA_ALREADY_ENROLLED} (an enrollment of a credential that is already
 * verified). The refresh endpoint owns {@link #SESSION_EXPIRED} (a refresh token that was not
 * accepted, whatever the reason: unknown, revoked, expired, reused or bound elsewhere). The
 * academic structure of {@code organization} owns {@link #ACADEMIC_YEAR_OVERLAP}, {@link
 * #ACADEMIC_YEAR_ALREADY_ACTIVE}, {@link #ACADEMIC_YEAR_CLOSED}, {@link #DUPLICATE_NAME} and {@link
 * #INACTIVE_REFERENCE} (all {@code 409}); its {@code 404} is {@link #RESOURCE_NOT_FOUND}. The student
 * registry of {@code students} owns {@link #DUPLICATE_STUDENT_CODE} and {@link #DUPLICATE_NATIONAL_ID}
 * (both {@code 409}) and uses {@link #RESOURCE_NOT_FOUND} for its {@code 404}. The enrollments of
 * {@code students} own {@link #STUDENT_NOT_ACTIVE}, {@link #SECTION_FULL}, {@link
 * #DUPLICATE_ACTIVE_ENROLLMENT}, {@link #INVALID_ENROLLMENT_STATE} and {@link #TRANSFER_YEAR_MISMATCH} (all
 * {@code 409}) and reuse {@link #INACTIVE_REFERENCE} (an inactive section), {@link #ACADEMIC_YEAR_CLOSED}
 * and {@link #VALIDATION_FAILED} (a date out of range, with the field). The guardians of {@code guardians} own
 * {@link #INVALID_RESPONSIBILITY_SPLIT} ({@code 400}, with the field and the rule that is broken) and {@link
 * #GUARDIAN_NOT_ACTIVE} ({@code 409}, also the answer to a grant of consent for an inactive guardian), reuse
 * {@link #DUPLICATE_NATIONAL_ID} and {@link #STUDENT_NOT_ACTIVE} and use {@link #RESOURCE_NOT_FOUND} for their
 * {@code 404}. The consents of {@code guardians} own {@link #CONSENT_CHANNEL_UNAVAILABLE} ({@code 409}: a grant for a
 * channel the guardian has no contact data for) and use {@link #VALIDATION_FAILED} with the field. The imports of
 * {@code imports} own {@link #IMPORT_NOT_SIMULATED} (a file applied that the account never simulated) and {@link
 * #IMPORT_FILE_CHANGED} (a file that is not the one the account simulated last), both {@code 409}, and use {@link
 * #VALIDATION_FAILED} with the list {@code errors} for a file that cannot be read. The
 * payment concepts of {@code catalog} own {@link #DUPLICATE_PAYMENT_CONCEPT_CODE} ({@code 409}: a code the
 * institution already uses, whatever its capitals) and use {@link #VALIDATION_FAILED} and {@link
 * #RESOURCE_NOT_FOUND}. The price lists of {@code catalog} own {@link #PRICE_VALIDITY_OVERLAP} ({@code 409}: a price
 * whose validity overlaps another of the same concept in the list), {@link #PRICE_LIST_ARCHIVED} ({@code 409}: a price
 * for an archived list) and {@link #STALE_VERSION} ({@code 409}: an edit of a list or of a payment concept that names a
 * version other than the current one), and reuse {@link #INACTIVE_REFERENCE} for a price of an inactive concept. The
 * tax rates of {@code catalog} own {@link #DUPLICATE_TAX_RATE_CODE} ({@code 409}: a code the institution already uses,
 * whatever its capitals) and {@link #TAX_RATE_PERIOD_OVERLAP} ({@code 409}: a period whose validity overlaps another of
 * the same rate), and reuse {@link #STALE_VERSION} and {@link #INACTIVE_REFERENCE} (a period of an inactive rate, or a
 * concept assigned an inactive rate). The
 * institution codes belong to a later change and do not exist yet. {@link
 * #AUTHENTICATION_REQUIRED} names the observable condition and never the cause, which is what
 * makes the denial uniform.
 *
 * <p>The {@code type} of a problem is derived from the code and from nothing else: not from a
 * class name, a message or a stack trace.
 */
public enum ProblemCode {

    VALIDATION_FAILED("validation-failed", 400),
    INVALID_RESPONSIBILITY_SPLIT("invalid-responsibility-split", 400),
    IDEMPOTENCY_KEY_MISSING("idempotency-key-missing", 400),
    AUTHENTICATION_REQUIRED("authentication-required", 401),
    TOKEN_INVALID("token-invalid", 401),
    TOKEN_EXPIRED("token-expired", 401),
    AUTHENTICATION_FAILED("authentication-failed", 401),
    SECOND_FACTOR_INVALID("second-factor-invalid", 401),
    SESSION_EXPIRED("session-expired", 401),
    CSRF_INVALID("csrf-invalid", 403),
    FORBIDDEN("forbidden", 403),
    RESOURCE_NOT_FOUND("resource-not-found", 404),
    METHOD_NOT_ALLOWED("method-not-allowed", 405),
    IDEMPOTENCY_CONFLICT("idempotency-conflict", 409),
    MFA_ALREADY_ENROLLED("mfa-already-enrolled", 409),
    ACADEMIC_YEAR_OVERLAP("academic-year-overlap", 409),
    ACADEMIC_YEAR_ALREADY_ACTIVE("academic-year-already-active", 409),
    ACADEMIC_YEAR_CLOSED("academic-year-closed", 409),
    DUPLICATE_NAME("duplicate-name", 409),
    INACTIVE_REFERENCE("inactive-reference", 409),
    DUPLICATE_STUDENT_CODE("duplicate-student-code", 409),
    DUPLICATE_NATIONAL_ID("duplicate-national-id", 409),
    STUDENT_NOT_ACTIVE("student-not-active", 409),
    SECTION_FULL("section-full", 409),
    DUPLICATE_ACTIVE_ENROLLMENT("duplicate-active-enrollment", 409),
    INVALID_ENROLLMENT_STATE("invalid-enrollment-state", 409),
    TRANSFER_YEAR_MISMATCH("transfer-year-mismatch", 409),
    GUARDIAN_NOT_ACTIVE("guardian-not-active", 409),
    CONSENT_CHANNEL_UNAVAILABLE("consent-channel-unavailable", 409),
    IMPORT_NOT_SIMULATED("import-not-simulated", 409),
    IMPORT_FILE_CHANGED("import-file-changed", 409),
    DUPLICATE_PAYMENT_CONCEPT_CODE("duplicate-payment-concept-code", 409),
    PRICE_VALIDITY_OVERLAP("price-validity-overlap", 409),
    PRICE_LIST_ARCHIVED("price-list-archived", 409),
    DUPLICATE_TAX_RATE_CODE("duplicate-tax-rate-code", 409),
    TAX_RATE_PERIOD_OVERLAP("tax-rate-period-overlap", 409),
    PLAN_NOT_EDITABLE("plan-not-editable", 409),
    PLAN_WITHOUT_ITEMS("plan-without-items", 409),
    PLAN_ITEM_INVALID("plan-item-invalid", 409),
    ACCRUAL_RUN_IN_PROGRESS("accrual-run-in-progress", 409),
    CHARGE_ALREADY_VOIDED("charge-already-voided", 409),
    CHARGE_NOT_VOIDABLE("charge-not-voidable", 409),
    DUPLICATE_PLAN_ITEM("duplicate-plan-item", 409),
    DUPLICATE_ACCOUNT_CODE("duplicate-account-code", 409),
    ACCOUNT_IN_USE("account-in-use", 409),
    POSTING_ACCOUNT_INVALID("posting-account-invalid", 409),
    STALE_VERSION("stale-version", 409),
    CASH_SESSION_ALREADY_OPEN("cash-session-already-open", 409),
    CASH_SESSION_NOT_OPEN("cash-session-not-open", 409),
    CASH_SESSION_NOT_AWAITING_APPROVAL("cash-session-not-awaiting-approval", 409),
    CASH_DIFFERENCE_REASON_REQUIRED("cash-difference-reason-required", 400),
    CASH_EXPECTED_NEGATIVE("cash-expected-negative", 409),
    CASH_APPROVAL_SAME_ACTOR("cash-approval-same-actor", 403),
    CHARGE_HAS_PAYMENTS("charge-has-payments", 409),
    POSTING_ACCOUNTS_INCOMPLETE("posting-accounts-incomplete", 409),
    DUPLICATE_TRANSFER_REFERENCE("duplicate-transfer-reference", 409),
    SELF_APPROVAL_FORBIDDEN("self-approval-forbidden", 403),
    CREDIT_NOTE_SAME_ACTOR("credit-note-same-actor", 403),
    INVOICE_VOID_ISSUER_CANNOT_DECIDE("invoice-void-issuer-cannot-decide", 403),
    INVOICE_VOID_REQUESTER_CANNOT_DECIDE("invoice-void-requester-cannot-decide", 403),
    PAYMENT_NOT_DECLARED("payment-not-declared", 409),
    DUPLICATE_SCHOLARSHIP_CODE("duplicate-scholarship-code", 409),
    SCHOLARSHIP_BENEFIT_LOCKED("scholarship-benefit-locked", 409),
    SCHOLARSHIP_SCOPE_LOCKED("scholarship-scope-locked", 409),
    SCHOLARSHIP_AWARD_OVERLAP("scholarship-award-overlap", 409),
    INVALID_AWARD_STATE("invalid-award-state", 409),
    DUPLICATE_DISCOUNT_CODE("duplicate-discount-code", 409),
    DISCOUNT_BENEFIT_LOCKED("discount-benefit-locked", 409),
    DISCOUNT_SCOPE_LOCKED("discount-scope-locked", 409),
    DISCOUNT_ASSIGNMENT_OVERLAP("discount-assignment-overlap", 409),
    INVALID_DISCOUNT_ASSIGNMENT_STATE("invalid-discount-assignment-state", 409),
    DISCOUNT_PENDING_APPROVAL("discount-pending-approval", 409),
    INVALID_DISCOUNT_CHANGE_STATE("invalid-discount-change-state", 409),
    DISCOUNT_TERMS_CHANGED("discount-terms-changed", 409),
    APPROVAL_EXPIRED("approval-expired", 409),
    MANUAL_CHARGE_ALREADY_DECIDED("manual-charge-already-decided", 409),
    MANUAL_CHARGE_TERMS_CHANGED("manual-charge-terms-changed", 409),
    MANUAL_CHARGE_TAX_UNAVAILABLE("manual-charge-tax-unavailable", 409),
    STUDENT_NOT_ENROLLED("student-not-enrolled", 409),
    ADJUSTMENT_EXCEEDS_BALANCE("adjustment-exceeds-balance", 409),
    CHARGE_NOT_ADJUSTABLE("charge-not-adjustable", 409),
    ADJUSTMENT_ALREADY_DECIDED("adjustment-already-decided", 409),
    CHARGE_HAS_ADJUSTMENTS("charge-has-adjustments", 409),
    PAYMENT_NOT_REVERSIBLE("payment-not-reversible", 409),
    PAYMENT_REVERSAL_PENDING("payment-reversal-pending", 409),
    PAYMENT_REVERSAL_ALREADY_DECIDED("payment-reversal-already-decided", 409),
    CREDIT_TRANSFERRED("credit-transferred", 409),
    CREDIT_TRANSFER_ALREADY_DECIDED("credit-transfer-already-decided", 409),
    CREDIT_REFUNDED("credit-refunded", 409),
    CREDIT_REFUND_ALREADY_DECIDED("credit-refund-already-decided", 409),
    CREDIT_REFUND_NOT_APPROVED("credit-refund-not-approved", 409),
    CAI_RANGE_OVERLAP("cai-range-overlap", 409),
    CAI_RANGE_ACTIVE_EXISTS("cai-range-active-exists", 409),
    CAI_RANGE_EXPIRED("cai-range-expired", 409),
    INVALID_CAI_RANGE_STATE("invalid-cai-range-state", 409),
    CAI_RANGE_NOT_ACTIVE("cai-range-not-active", 409),
    CAI_RANGE_EXHAUSTED("cai-range-exhausted", 409),
    CAI_RANGE_DEADLINE_PASSED("cai-range-deadline-passed", 409),
    NO_ACTIVE_CAI_RANGE("no-active-cai-range", 409),
    INVALID_DUNNING_RULE_STATE("invalid-dunning-rule-state", 409),
    DUNNING_RULE_ACTIVE_EXISTS("dunning-rule-active-exists", 409),
    DUNNING_RULE_START_PASSED("dunning-rule-start-passed", 409),
    DUNNING_RULE_START_NOT_AFTER_ACTIVE("dunning-rule-start-not-after-active", 409),
    NO_ACTIVE_DUNNING_RULE("no-active-dunning-rule", 409),
    PAYMENT_NOT_INVOICEABLE("payment-not-invoiceable", 409),
    PAYMENT_ALREADY_INVOICED("payment-already-invoiced", 409),
    PAYMENT_INVOICED("payment-invoiced", 409),
    CREDIT_NOTE_INVOICE_VOIDED("credit-note-invoice-voided", 409),
    CREDIT_NOTE_EXCEEDS_CHARGE_POSTING("credit-note-exceeds-charge-posting", 409),
    CREDIT_NOTE_STUDENTS_DIFFER("credit-note-students-differ", 409),
    FISCAL_DOCUMENT_ALREADY_VOIDED("fiscal-document-already-voided", 409),
    INVOICE_HAS_CREDIT_NOTES("invoice-has-credit-notes", 409),
    INVOICE_VOID_WINDOW_CLOSED("invoice-void-window-closed", 409),
    INVOICE_VOID_REQUEST_PENDING("invoice-void-request-pending", 409),
    INVOICE_VOID_REQUEST_ALREADY_DECIDED("invoice-void-request-already-decided", 409),
    INVOICE_VOID_REQUEST_EXPIRED("invoice-void-request-expired", 409),
    UNSUPPORTED_MEDIA_TYPE("unsupported-media-type", 415),
    IDEMPOTENCY_PAYLOAD_MISMATCH("idempotency-payload-mismatch", 422),
    NOTHING_TO_APPLY("nothing-to-apply", 422),
    NOT_A_SIBLING("not-a-sibling", 422),
    TRANSFER_EXCEEDS_AVAILABLE("transfer-exceeds-available", 422),
    REFUND_EXCEEDS_AVAILABLE("refund-exceeds-available", 422),
    NOT_A_GUARDIAN_OF_STUDENT("not-a-guardian-of-student", 422),
    CREDIT_NOTE_EXCEEDS_UNCREDITED("credit-note-exceeds-uncredited", 422),
    CREDIT_NOTE_REASON_REQUIRED("credit-note-reason-required", 422),
    INVOICE_VOID_REASON_INVALID("invoice-void-reason-invalid", 422),
    INVOICE_RECEIVER_MISSING("invoice-receiver-missing", 422),
    PAYMENT_NOTHING_TO_INVOICE("payment-nothing-to-invoice", 422),
    INVALID_FISCAL_DOCUMENT("invalid-fiscal-document", 422),
    TOO_MANY_REQUESTS("too-many-requests", 429),
    INTERNAL_ERROR("internal-error", 500),
    CAPACITY_EXCEEDED("capacity-exceeded", 503);

    private static final String TYPE_BASE = "https://confia.hn/problems/";
    private static final String KEY_PREFIX = "problem.";

    private final String code;
    private final int status;

    ProblemCode(String code, int status) {
        this.code = code;
        this.status = status;
    }

    /** The stable code, in kebab case. */
    public String code() {
        return code;
    }

    /** The HTTP status of a response that carries this code. */
    public int status() {
        return status;
    }

    /** The problem {@code type}: the stable base followed by the code. */
    public URI type() {
        return URI.create(TYPE_BASE + code);
    }

    /** The catalog key of the {@code title}. */
    public String titleKey() {
        return KEY_PREFIX + code + ".title";
    }

    /** The catalog key of the {@code detail}. */
    public String detailKey() {
        return KEY_PREFIX + code + ".detail";
    }

    /**
     * The code that answers an HTTP status someone else chose, the one rule of the container's
     * error report and of the MVC translator: {@code 401}, {@code 403}, {@code 404}, {@code 405},
     * {@code 415}, {@code 429} and {@code 503} have their own codes, any other client error is
     * {@link #VALIDATION_FAILED}, and any other server error is {@link #INTERNAL_ERROR}. The
     * status of the answer is the one of the code, not the one given, so a body and its response
     * always agree.
     */
    public static ProblemCode forStatus(int status) {
        return switch (status) {
            case 401 -> AUTHENTICATION_REQUIRED;
            case 403 -> FORBIDDEN;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 429 -> TOO_MANY_REQUESTS;
            case 503 -> CAPACITY_EXCEEDED;
            default -> status >= 500 ? INTERNAL_ERROR : VALIDATION_FAILED;
        };
    }

    /** The code with exactly this text, or empty for an unknown, misspelled or {@code null} one. */
    public static Optional<ProblemCode> ofCode(String code) {
        for (ProblemCode candidate : values()) {
            if (candidate.code.equals(code)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }
}
