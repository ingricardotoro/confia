package com.confia.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.shared.web.problem.ProblemCode;
import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Specs/web-edge, requirements "El {@code type} del error se deriva del código estable del error"
 * and "Catálogo de códigos de error y estados HTTP con productor en este cambio" (design.md
 * decision 8): the codes this change can produce, their status, and a {@code type} that depends on
 * the code and on nothing else.
 */
class ProblemCodeTest {

    private static final Pattern KEBAB_CASE = Pattern.compile("[a-z]+(-[a-z]+)*");

    @Test
    void thisChangeOwnsExactlyTheCodesItCanProduce() {
        assertThat(Arrays.stream(ProblemCode.values()).map(ProblemCode::code))
                .containsExactlyInAnyOrder("validation-failed", "authentication-required",
                        "forbidden", "resource-not-found", "method-not-allowed",
                        "idempotency-conflict", "unsupported-media-type",
                        "idempotency-key-missing", "idempotency-payload-mismatch",
                        "too-many-requests", "internal-error", "capacity-exceeded", "token-invalid",
                        "token-expired", "csrf-invalid", "authentication-failed", "second-factor-invalid",
                        "session-expired", "mfa-already-enrolled", "academic-year-overlap",
                        "academic-year-already-active", "academic-year-closed", "duplicate-name",
                        "inactive-reference", "duplicate-student-code", "duplicate-national-id",
                        "student-not-active", "section-full", "duplicate-active-enrollment",
                        "invalid-enrollment-state", "transfer-year-mismatch", "invalid-responsibility-split",
                        "guardian-not-active", "consent-channel-unavailable", "import-not-simulated",
                        "import-file-changed", "duplicate-payment-concept-code", "price-validity-overlap",
                        "price-list-archived", "duplicate-tax-rate-code", "tax-rate-period-overlap", "plan-not-editable", "plan-without-items",
                        "duplicate-plan-item", "plan-item-invalid", "accrual-run-in-progress", "charge-already-voided", "charge-not-voidable",
                        "duplicate-account-code", "account-in-use", "posting-account-invalid", "stale-version",
                        "cash-session-already-open", "cash-session-not-open", "cash-session-not-awaiting-approval", "cash-difference-reason-required", "cash-expected-negative", "cash-approval-same-actor",
                        "charge-has-payments", "posting-accounts-incomplete", "duplicate-transfer-reference", "self-approval-forbidden", "payment-not-declared", "duplicate-scholarship-code", "scholarship-benefit-locked", "scholarship-scope-locked", "scholarship-award-overlap", "invalid-award-state", "duplicate-discount-code", "discount-benefit-locked", "discount-scope-locked", "discount-assignment-overlap", "invalid-discount-assignment-state", "discount-pending-approval", "invalid-discount-change-state", "discount-terms-changed", "approval-expired", "manual-charge-already-decided", "manual-charge-terms-changed", "manual-charge-tax-unavailable", "student-not-enrolled", "adjustment-exceeds-balance", "charge-not-adjustable", "adjustment-already-decided", "charge-has-adjustments", "payment-not-reversible", "payment-reversal-pending", "payment-reversal-already-decided", "nothing-to-apply", "credit-transferred", "credit-transfer-already-decided", "not-a-sibling", "transfer-exceeds-available", "credit-refunded", "credit-refund-already-decided", "credit-refund-not-approved", "refund-exceeds-available", "not-a-guardian-of-student",
                        "cai-range-overlap", "cai-range-active-exists", "cai-range-expired", "invalid-cai-range-state",
                        "cai-range-not-active", "cai-range-exhausted", "cai-range-deadline-passed", "no-active-cai-range", "invalid-dunning-rule-state", "dunning-rule-active-exists", "dunning-rule-start-passed", "dunning-rule-start-not-after-active", "no-active-dunning-rule", "payment-not-invoiceable", "payment-already-invoiced", "payment-invoiced", "invoice-receiver-missing", "payment-nothing-to-invoice", "invalid-fiscal-document",
                        "credit-note-same-actor", "credit-note-invoice-voided", "credit-note-exceeds-uncredited",
                        "credit-note-exceeds-charge-posting", "credit-note-reason-required", "credit-note-students-differ",
                        "invoice-void-issuer-cannot-decide", "invoice-void-requester-cannot-decide", "fiscal-document-already-voided",
                        "invoice-has-credit-notes", "invoice-void-window-closed", "invoice-void-request-pending",
                        "invoice-void-request-already-decided", "invoice-void-request-expired", "invoice-void-reason-invalid");
    }

    @Test
    void everyCodeIsUniqueAndKebabCase() {
        List<String> codes = Arrays.stream(ProblemCode.values()).map(ProblemCode::code).toList();
        assertThat(codes).as("a code can never repeat").doesNotHaveDuplicates();
        assertThat(codes).allSatisfy(code -> assertThat(code).matches(KEBAB_CASE));
    }

    @ParameterizedTest
    @CsvSource({"validation-failed, 400", "idempotency-key-missing, 400",
            "authentication-required, 401", "forbidden, 403",
            "resource-not-found, 404", "method-not-allowed, 405", "idempotency-conflict, 409",
            "unsupported-media-type, 415", "idempotency-payload-mismatch, 422",
            "too-many-requests, 429", "internal-error, 500", "capacity-exceeded, 503",
            "token-invalid, 401", "token-expired, 401", "csrf-invalid, 403",
            "authentication-failed, 401", "second-factor-invalid, 401", "session-expired, 401",
            "mfa-already-enrolled, 409", "academic-year-overlap, 409",
            "academic-year-already-active, 409", "academic-year-closed, 409", "duplicate-name, 409",
            "inactive-reference, 409", "duplicate-student-code, 409", "duplicate-national-id, 409",
            "student-not-active, 409", "section-full, 409", "duplicate-active-enrollment, 409",
            "invalid-enrollment-state, 409", "transfer-year-mismatch, 409",
            "invalid-responsibility-split, 400", "guardian-not-active, 409",
            "consent-channel-unavailable, 409", "import-not-simulated, 409", "import-file-changed, 409",
            "duplicate-payment-concept-code, 409", "price-validity-overlap, 409", "price-list-archived, 409",
            "duplicate-tax-rate-code, 409", "tax-rate-period-overlap, 409", "plan-not-editable, 409",
            "plan-without-items, 409", "duplicate-plan-item, 409", "plan-item-invalid, 409", "accrual-run-in-progress, 409", "charge-already-voided, 409", "charge-not-voidable, 409",
            "duplicate-account-code, 409", "account-in-use, 409", "posting-account-invalid, 409", "stale-version, 409",
            "cash-session-already-open, 409", "cash-session-not-open, 409", "cash-session-not-awaiting-approval, 409", "cash-difference-reason-required, 400", "cash-expected-negative, 409", "cash-approval-same-actor, 403",
            "charge-has-payments, 409", "posting-accounts-incomplete, 409", "duplicate-transfer-reference, 409", "self-approval-forbidden, 403", "payment-not-declared, 409", "duplicate-scholarship-code, 409", "scholarship-benefit-locked, 409", "scholarship-scope-locked, 409", "scholarship-award-overlap, 409", "invalid-award-state, 409", "duplicate-discount-code, 409", "discount-benefit-locked, 409", "discount-scope-locked, 409", "discount-assignment-overlap, 409", "invalid-discount-assignment-state, 409", "discount-pending-approval, 409", "invalid-discount-change-state, 409", "discount-terms-changed, 409", "approval-expired, 409", "manual-charge-already-decided, 409", "manual-charge-terms-changed, 409", "manual-charge-tax-unavailable, 409", "student-not-enrolled, 409", "adjustment-exceeds-balance, 409", "charge-not-adjustable, 409", "adjustment-already-decided, 409", "charge-has-adjustments, 409", "payment-not-reversible, 409", "payment-reversal-pending, 409", "payment-reversal-already-decided, 409", "nothing-to-apply, 422", "credit-transferred, 409", "credit-transfer-already-decided, 409", "not-a-sibling, 422", "transfer-exceeds-available, 422", "credit-refunded, 409", "credit-refund-already-decided, 409", "credit-refund-not-approved, 409", "refund-exceeds-available, 422", "not-a-guardian-of-student, 422",
            "cai-range-overlap, 409", "cai-range-active-exists, 409", "cai-range-expired, 409", "invalid-cai-range-state, 409",
            "cai-range-not-active, 409", "cai-range-exhausted, 409", "cai-range-deadline-passed, 409", "no-active-cai-range, 409", "invalid-dunning-rule-state, 409", "dunning-rule-active-exists, 409", "dunning-rule-start-passed, 409", "dunning-rule-start-not-after-active, 409", "no-active-dunning-rule, 409",
            "payment-not-invoiceable, 409", "payment-already-invoiced, 409", "payment-invoiced, 409",
            "invoice-receiver-missing, 422", "payment-nothing-to-invoice, 422", "invalid-fiscal-document, 422",
            "credit-note-same-actor, 403", "credit-note-invoice-voided, 409", "credit-note-exceeds-uncredited, 422",
            "credit-note-exceeds-charge-posting, 409", "credit-note-reason-required, 422", "credit-note-students-differ, 409",
            "invoice-void-issuer-cannot-decide, 403", "invoice-void-requester-cannot-decide, 403", "fiscal-document-already-voided, 409",
            "invoice-has-credit-notes, 409", "invoice-void-window-closed, 409", "invoice-void-request-pending, 409",
            "invoice-void-request-already-decided, 409", "invoice-void-request-expired, 409", "invoice-void-reason-invalid, 422"})
    void eachCodeCarriesItsHttpStatus(String code, int status) {
        assertThat(ProblemCode.ofCode(code)).get().extracting(ProblemCode::status)
                .isEqualTo(status);
    }

    @ParameterizedTest
    @ValueSource(strings = {"validation-failed", "authentication-required", "forbidden",
            "resource-not-found", "method-not-allowed", "unsupported-media-type",
            "too-many-requests", "internal-error", "capacity-exceeded", "idempotency-conflict",
            "idempotency-payload-mismatch", "idempotency-key-missing", "token-invalid",
            "token-expired", "csrf-invalid", "authentication-failed", "second-factor-invalid",
            "session-expired", "mfa-already-enrolled", "academic-year-overlap",
            "academic-year-already-active", "academic-year-closed", "duplicate-name",
            "inactive-reference", "duplicate-student-code", "duplicate-national-id",
            "student-not-active", "section-full", "duplicate-active-enrollment", "invalid-enrollment-state",
            "transfer-year-mismatch", "invalid-responsibility-split", "guardian-not-active",
            "consent-channel-unavailable", "import-not-simulated", "import-file-changed",
            "duplicate-payment-concept-code", "price-validity-overlap", "price-list-archived",
            "duplicate-tax-rate-code", "tax-rate-period-overlap", "plan-not-editable", "plan-without-items",
            "duplicate-plan-item", "plan-item-invalid", "accrual-run-in-progress", "charge-already-voided", "charge-not-voidable",
            "duplicate-account-code", "account-in-use", "posting-account-invalid", "stale-version",
            "cash-session-already-open", "cash-session-not-open", "cash-session-not-awaiting-approval", "cash-difference-reason-required", "cash-expected-negative", "cash-approval-same-actor",
            "charge-has-payments", "posting-accounts-incomplete", "duplicate-transfer-reference", "self-approval-forbidden", "payment-not-declared", "duplicate-scholarship-code", "scholarship-benefit-locked", "scholarship-scope-locked", "scholarship-award-overlap", "invalid-award-state", "duplicate-discount-code", "discount-benefit-locked", "discount-scope-locked", "discount-assignment-overlap", "invalid-discount-assignment-state", "discount-pending-approval", "invalid-discount-change-state", "discount-terms-changed",
            "cai-range-overlap", "cai-range-active-exists", "cai-range-expired", "invalid-cai-range-state"})
    void theTypeIsTheStableBaseFollowedByTheCodeAndNothingElse(String code) {
        ProblemCode problem = ProblemCode.ofCode(code).orElseThrow();
        assertThat(problem.type()).isEqualTo(URI.create("https://confia.hn/problems/" + code));
        assertThat(problem.type()).as("the same code always yields the same type")
                .isEqualTo(ProblemCode.ofCode(code).orElseThrow().type());
    }

    @Test
    void differentCodesYieldDifferentTypes() {
        Set<URI> types = new HashSet<>();
        for (ProblemCode problem : ProblemCode.values()) {
            types.add(problem.type());
        }
        assertThat(types).hasSize(ProblemCode.values().length);
    }

    @Test
    void messageKeysFollowThePatternTheCatalogUses() {
        assertThat(ProblemCode.AUTHENTICATION_REQUIRED.titleKey())
                .isEqualTo("problem.authentication-required.title");
        assertThat(ProblemCode.AUTHENTICATION_REQUIRED.detailKey())
                .isEqualTo("problem.authentication-required.detail");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "institution-not-found", "institution-inactive", "Forbidden", "", "forbidden "})
    void anUnknownOrMisspelledCodeIsNotACode(String code) {
        assertThat(ProblemCode.ofCode(code)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"400, validation-failed", "401, authentication-required", "403, forbidden",
            "404, resource-not-found", "405, method-not-allowed", "406, validation-failed",
            "409, validation-failed", "413, validation-failed", "415, unsupported-media-type",
            "429, too-many-requests", "431, validation-failed", "500, internal-error",
            "503, capacity-exceeded"})
    void theCodeOfAnHttpStatusIsTheOneRuleTheValveAndTheTranslatorShare(int status, String code) {
        assertThat(ProblemCode.forStatus(status).code()).isEqualTo(code);
    }

    @Test
    void aNullCodeIsNotACodeEither() {
        assertThat(ProblemCode.ofCode(null)).isEmpty();
    }
}
