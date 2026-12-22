import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/** The business codes of the reversals that have the text of their own code in the shared catalog (`payment-invoiced`: a payment with an issued invoice is not reversed while voids and credit notes do not exist). */
const OWN_CODES = ["payment-not-reversible", "payment-reversal-pending", "payment-reversal-already-decided", "credit-transferred", "credit-refunded", "payment-invoiced"] as const;

/** The codes whose general text speaks of another thing (the cashbox, a charge, a payment), so the reversal says it its own way. */
const REVERSAL_MESSAGES = {
  "self-approval-forbidden": "payments.reversal.errors.selfApproval",
  "cash-session-not-open": "payments.reversal.errors.cashSessionNotOpen",
  "cash-expected-negative": "payments.reversal.errors.cashExpectedNegative",
  "approval-expired": "payments.reversal.errors.expired",
} as const;

/** The nested field names of the reason of a 400, so the error lands under the one control the form has. */
function fieldOf(error: { readonly field: string; readonly reason: string }): { readonly field: string; readonly reason: string } {
  if (error.field === "reason" && error.reason === "size") return { field: "reason", reason: "cash-reason-length" };
  if (error.field === "reason" && error.reason === "pattern") return { field: "reason", reason: "cash-reason-control" };
  return error;
}

/**
 * Sorts a failed write of the reversals. The person who requested a reversal cannot decide it (`self-approval-forbidden`); a cash payment whose session is
 * no longer open cannot be reversed (`cash-session-not-open`: that money comes back by refund) and a reversal that would leave the expected cash below zero
 * is refused; a request that expired, was decided meanwhile, or whose payment is no longer reversible has its own text. The field errors of a 400 go to the
 * reason field; every other code goes through the shared classifier.
 */
export function classifyReversalFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind !== "problem") return classifyOrganizationFailure(result);
  const { code, errors, traceId } = result.problem;
  const trace = traceId === undefined ? {} : { traceId };
  if (code in REVERSAL_MESSAGES) return { kind: "message", key: REVERSAL_MESSAGES[code as keyof typeof REVERSAL_MESSAGES], ...trace };
  if ((OWN_CODES as readonly string[]).includes(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  if (code === "validation-failed" && errors.length > 0) return { kind: "fields", errors: errors.map(fieldOf) };
  return classifyOrganizationFailure(result);
}

/** What a rejected write holds, as the failure a form or a dialog shows and whether the server may have done it (so the same intent is sent again). */
export function reversalFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyReversalFailure(result), outcomeUnknown };
}
