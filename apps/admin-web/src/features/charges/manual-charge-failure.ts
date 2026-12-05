import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/** The business codes of the manual charges that have a text of their own. */
const OWN_CODES = ["approval-expired", "manual-charge-already-decided", "manual-charge-terms-changed", "manual-charge-tax-unavailable", "student-not-enrolled"] as const;

/** What the server says of one field, as the form words it: the amount travels nested, and the reason and the amount have bounded texts of their own. */
export function fieldOf(error: { readonly field: string; readonly reason: string }): { readonly field: string; readonly reason: string } {
  if (error.field === "amount.currency") return { field: "currency", reason: error.reason };
  if (error.field === "amount.amount") {
    return { field: "amount", reason: error.reason === "pattern" ? "amount-format" : error.reason === "positive" || error.reason === "decimal-min" || error.reason === "min" ? "amount-positive" : error.reason };
  }
  if (error.field === "reason" && error.reason === "size") return { field: "reason", reason: "cash-reason-length" };
  if (error.field === "reason" && error.reason === "pattern") return { field: "reason", reason: "cash-reason-control" };
  return error;
}

/**
 * Sorts a failed write of the manual charges. The person who requested a charge cannot decide it (`self-approval-forbidden`), which has its own text;
 * each business code of the cut (an expired request, one already decided, a tax that changed or cannot be applied, a student with no enrollment) has the
 * message of its code; the field errors of a 400 go to the fields of the form; and every other code goes through the shared classifier.
 */
export function classifyManualChargeFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind !== "problem") return classifyOrganizationFailure(result);
  const { code, errors, traceId } = result.problem;
  const trace = traceId === undefined ? {} : { traceId };
  if (code === "self-approval-forbidden") return { kind: "message", key: "charges.manualCharge.errors.selfApproval", ...trace };
  if ((OWN_CODES as readonly string[]).includes(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  if (code === "validation-failed" && errors.length > 0) return { kind: "fields", errors: errors.map(fieldOf) };
  return classifyOrganizationFailure(result);
}

/** What a rejected write holds, as the failure a form or a dialog shows and whether the server may have done it (so the same intent is sent again). */
export function manualChargeFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyManualChargeFailure(result), outcomeUnknown };
}
