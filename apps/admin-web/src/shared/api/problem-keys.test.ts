import { describe, expect, it } from "vitest";
import admin from "../../i18n/locales/es-HN/admin.json";
import { flattenCatalogKeys } from "../../test/text-keys.ts";
import { KNOWN_PROBLEM_CODES } from "./problem.ts";
import { PROBLEM_KEYS } from "./problem-keys.ts";

// admin-web-foundations-and-session, task 4.1 (AW48, design.md D7 and section 7). The type check
// proves the map is exhaustive; this proves each key it names exists in the catalog and reads right.
const CATALOG_KEYS = flattenCatalogKeys(admin);

describe("PROBLEM_KEYS", () => {
  it("names exactly the known codes and the unknown case", () => {
    expect(Object.keys(PROBLEM_KEYS).sort()).toEqual([...KNOWN_PROBLEM_CODES, "unknown"].sort());
  });

  it("names only keys that exist in the es-HN admin catalog", () => {
    for (const [code, key] of Object.entries(PROBLEM_KEYS)) {
      expect(CATALOG_KEYS, code).toContain(key);
    }
  });

  it.each([
    ["authentication-failed", "problem.authenticationFailed"],
    ["second-factor-invalid", "problem.secondFactorInvalid"],
    ["session-expired", "notice.sessionExpired"],
    ["mfa-already-enrolled", "notice.alreadyEnrolled"],
    ["validation-failed", "problem.notProcessed"],
    ["too-many-requests", "problem.rateLimited"],
    ["capacity-exceeded", "problem.capacityExceeded"],
    ["token-invalid", "notice.verificationInterrupted"],
    ["token-expired", "notice.verificationInterrupted"],
    ["internal-error", "problem.unexpected"],
    ["unknown", "problem.unexpected"],
    ["forbidden", "problem.forbidden"],
    ["resource-not-found", "problem.notFound"],
    ["academic-year-overlap", "problem.academicYearOverlap"],
    ["academic-year-already-active", "problem.academicYearAlreadyActive"],
    ["academic-year-closed", "problem.academicYearClosed"],
    ["duplicate-name", "problem.duplicateName"],
    ["duplicate-payment-concept-code", "problem.duplicatePaymentConceptCode"],
    ["inactive-reference", "problem.inactiveReference"],
    ["duplicate-student-code", "problem.duplicateStudentCode"],
    ["duplicate-national-id", "problem.duplicateNationalId"],
    ["student-not-active", "problem.studentNotActive"],
    ["section-full", "problem.sectionFull"],
    ["duplicate-active-enrollment", "problem.duplicateActiveEnrollment"],
    ["invalid-enrollment-state", "problem.invalidEnrollmentState"],
    ["transfer-year-mismatch", "problem.transferYearMismatch"],
    ["invalid-responsibility-split", "problem.invalidResponsibilitySplit"],
    ["guardian-not-active", "problem.guardianNotActive"],
    ["consent-channel-unavailable", "problem.consentChannelUnavailable"],
    ["import-not-simulated", "problem.importNotSimulated"],
    ["import-file-changed", "problem.importFileChanged"],
    ["price-validity-overlap", "problem.priceValidityOverlap"],
    ["price-list-archived", "problem.priceListArchived"],
    ["duplicate-tax-rate-code", "problem.duplicateTaxRateCode"],
    ["tax-rate-period-overlap", "problem.taxRatePeriodOverlap"],
    ["plan-not-editable", "problem.planNotEditable"],
    ["plan-without-items", "problem.planWithoutItems"],
    ["duplicate-plan-item", "problem.duplicatePlanItem"],
    ["stale-version", "problem.staleVersion"],
    ["accrual-run-in-progress", "problem.accrualRunInProgress"],
    ["plan-item-invalid", "problem.planItemInvalid"],
    ["idempotency-key-missing", "problem.unexpected"],
    ["idempotency-payload-mismatch", "problem.idempotencyPayloadMismatch"],
    ["charge-already-voided", "problem.chargeAlreadyVoided"],
    ["charge-not-voidable", "problem.chargeNotVoidable"],
    ["cash-session-already-open", "problem.cashSessionAlreadyOpen"],
    ["cash-session-not-open", "problem.cashSessionNotOpen"],
    ["cash-session-not-awaiting-approval", "problem.cashSessionNotAwaitingApproval"],
    ["cash-expected-negative", "problem.cashExpectedNegative"],
    ["cash-difference-reason-required", "problem.cashDifferenceReasonRequired"],
    ["cash-approval-same-actor", "problem.cashApprovalSameActor"],
    ["posting-accounts-incomplete", "problem.postingAccountsIncomplete"],
    ["duplicate-transfer-reference", "problem.duplicateTransferReference"],
    ["self-approval-forbidden", "problem.selfApprovalForbidden"],
    ["payment-not-declared", "problem.paymentNotDeclared"],
    ["charge-has-payments", "problem.chargeHasPayments"],
    ["duplicate-scholarship-code", "problem.duplicateScholarshipCode"],
    ["scholarship-benefit-locked", "problem.scholarshipBenefitLocked"],
    ["scholarship-award-overlap", "problem.scholarshipAwardOverlap"],
    ["scholarship-scope-locked", "problem.scholarshipScopeLocked"],
    ["invalid-award-state", "problem.invalidAwardState"],
    ["duplicate-discount-code", "problem.duplicateDiscountCode"],
    ["discount-benefit-locked", "problem.discountBenefitLocked"],
    ["discount-scope-locked", "problem.discountScopeLocked"],
    ["discount-assignment-overlap", "problem.discountAssignmentOverlap"],
    ["invalid-discount-assignment-state", "problem.invalidDiscountAssignmentState"],
    ["discount-pending-approval", "problem.discountPendingApproval"],
    ["invalid-discount-change-state", "problem.invalidDiscountChangeState"],
    ["discount-terms-changed", "problem.discountTermsChanged"],
    ["approval-expired", "problem.approvalExpired"],
    ["manual-charge-already-decided", "problem.manualChargeAlreadyDecided"],
    ["manual-charge-terms-changed", "problem.manualChargeTermsChanged"],
    ["manual-charge-tax-unavailable", "problem.manualChargeTaxUnavailable"],
    ["student-not-enrolled", "problem.studentNotEnrolled"],
    ["adjustment-exceeds-balance", "problem.adjustmentExceedsBalance"],
    ["charge-not-adjustable", "problem.chargeNotAdjustable"],
    ["adjustment-already-decided", "problem.adjustmentAlreadyDecided"],
    ["charge-has-adjustments", "problem.chargeHasAdjustments"],
    ["payment-not-reversible", "problem.paymentNotReversible"],
    ["payment-reversal-pending", "problem.paymentReversalPending"],
    ["payment-reversal-already-decided", "problem.paymentReversalAlreadyDecided"],
    ["nothing-to-apply", "problem.nothingToApply"],
    ["transfer-exceeds-available", "problem.transferExceedsAvailable"],
    ["not-a-sibling", "problem.notASibling"],
    ["credit-transferred", "problem.creditTransferred"],
    ["credit-transfer-already-decided", "problem.creditTransferAlreadyDecided"],
    ["refund-exceeds-available", "problem.refundExceedsAvailable"],
    ["not-a-guardian-of-student", "problem.notAGuardianOfStudent"],
    ["credit-refunded", "problem.creditRefunded"],
    ["credit-refund-already-decided", "problem.creditRefundAlreadyDecided"],
    ["credit-refund-not-approved", "problem.creditRefundNotApproved"],
    ["cai-range-overlap", "problem.caiRangeOverlap"],
    ["cai-range-active-exists", "problem.caiRangeActiveExists"],
    ["cai-range-expired", "problem.caiRangeExpired"],
    ["invalid-cai-range-state", "problem.invalidCaiRangeState"],
    ["payment-not-invoiceable", "problem.paymentNotInvoiceable"],
    ["payment-already-invoiced", "problem.paymentAlreadyInvoiced"],
    ["no-active-cai-range", "problem.noActiveCaiRange"],
    ["cai-range-exhausted", "problem.caiRangeExhausted"],
    ["cai-range-deadline-passed", "problem.caiRangeDeadlinePassed"],
    ["invoice-receiver-missing", "problem.invoiceReceiverMissing"],
    ["payment-nothing-to-invoice", "problem.paymentNothingToInvoice"],
    ["payment-invoiced", "problem.paymentInvoiced"],
    ["credit-note-exceeds-uncredited", "problem.creditNoteExceedsUncredited"],
    ["credit-note-reason-required", "problem.creditNoteReasonRequired"],
    ["credit-note-same-actor", "problem.creditNoteSameActor"],
    ["credit-note-invoice-voided", "problem.creditNoteInvoiceVoided"],
    ["credit-note-exceeds-charge-posting", "problem.creditNoteExceedsChargePosting"],
    ["credit-note-students-differ", "problem.creditNoteStudentsDiffer"],
    ["invalid-fiscal-document", "problem.invalidFiscalDocument"],
    ["fiscal-document-already-voided", "problem.fiscalDocumentAlreadyVoided"],
    ["invoice-has-credit-notes", "problem.invoiceHasCreditNotes"],
    ["invoice-void-window-closed", "problem.invoiceVoidWindowClosed"],
    ["invoice-void-request-pending", "problem.invoiceVoidRequestPending"],
    ["invoice-void-request-already-decided", "problem.invoiceVoidRequestAlreadyDecided"],
    ["invoice-void-request-expired", "problem.invoiceVoidRequestExpired"],
    ["invoice-void-reason-invalid", "problem.invoiceVoidReasonInvalid"],
    ["invoice-void-issuer-cannot-decide", "problem.invoiceVoidIssuerCannotDecide"],
    ["invoice-void-requester-cannot-decide", "problem.invoiceVoidRequesterCannotDecide"],
  ] as const)("maps %s to %s", (code, key) => {
    expect(PROBLEM_KEYS[code]).toBe(key);
  });

  it("shows the generic message for every code that has no text of its own (design.md section 7)", () => {
    for (const code of ["csrf-invalid", "unsupported-media-type", "authentication-required"] as const) {
      expect(PROBLEM_KEYS[code], code).toBe("problem.unexpected");
    }
  });

  it("holds the texts fixed by the documentation, in the formal address", () => {
    expect(admin.problem.secondFactorInvalid).toBe("El código de verificación no es correcto o ya expiró. Genere uno nuevo en su aplicación.");
    expect(admin.problem.rateLimited).toBe("Hizo demasiadas solicitudes seguidas. Espere unos segundos e intente de nuevo.");
    expect(admin.problem.unexpected).toBe(
      "Ocurrió un error inesperado y la operación no se completó. Intente de nuevo; si el problema continúa, comparta el identificador con soporte.",
    );
  });
});
