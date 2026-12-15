import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/** The business codes of the refunds that have the text of their own code in the shared catalog. */
const OWN_CODES = [
  "refund-exceeds-available",
  "not-a-guardian-of-student",
  "credit-refund-already-decided",
  "credit-refund-not-approved",
  "credit-refunded",
  "posting-accounts-incomplete",
  "idempotency-payload-mismatch",
] as const;

/** The codes whose general text speaks of another thing (a payment, the cashbox), so the refund says it its own way. */
const REFUND_MESSAGES = {
  "self-approval-forbidden": "charges.refund.errors.selfApproval",
  "approval-expired": "charges.refund.errors.expired",
  "cash-session-not-open": "charges.refund.errors.cashSessionNotOpen",
  "cash-expected-negative": "charges.refund.errors.cashExpectedNegative",
} as const;

/** The nested field names of a 400, so the error lands under the control the form has. */
function fieldOf(error: { readonly field: string; readonly reason: string }): { readonly field: string; readonly reason: string } {
  if (error.field === "reason" && error.reason === "size") return { field: "reason", reason: "cash-reason-length" };
  if (error.field === "reason" && error.reason === "pattern") return { field: "reason", reason: "cash-reason-control" };
  if (error.field === "amount.amount") return { field: "amount", reason: error.reason === "pattern" ? "amount-format" : error.reason };
  if (error.field === "guardianId") return { field: "guardian", reason: "required" };
  if (error.field === "reference" && error.reason === "size") return { field: "reference", reason: "reference-length" };
  if ((error.field === "reference" || error.field === "bankName") && error.reason === "pattern") return { field: error.field, reason: "cash-reason-control" };
  return error;
}

/**
 * Sorts a failed write of the refunds. The person who requested a refund cannot decide it (`self-approval-forbidden`); the cashier with no session of their own
 * open, or whose session would be left below zero, has a text that says what to do; an amount the credit no longer reaches, a person who is not a current
 * guardian, a request decided or not yet approved, and one that expired each have their own text; the field errors of a 400 go to their fields; every other
 * code goes through the shared classifier, which keeps the trace id.
 */
export function classifyRefundFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind !== "problem") return classifyOrganizationFailure(result);
  const { code, errors, traceId } = result.problem;
  const trace = traceId === undefined ? {} : { traceId };
  if (code in REFUND_MESSAGES) return { kind: "message", key: REFUND_MESSAGES[code as keyof typeof REFUND_MESSAGES], ...trace };
  if ((OWN_CODES as readonly string[]).includes(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  if (code === "validation-failed" && errors.length > 0) return { kind: "fields", errors: errors.map(fieldOf) };
  return classifyOrganizationFailure(result);
}

/** What a rejected write holds, as the failure a dialog shows and whether the server may have done it (so the same intent is sent again). */
export function refundFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyRefundFailure(result), outcomeUnknown };
}
