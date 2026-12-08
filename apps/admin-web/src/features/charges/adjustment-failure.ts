import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";
import { fieldOf } from "./manual-charge-failure.ts";

/** The business codes of the adjustments that have a text of their own (the missing posting account reuses the one of the charges). */
const OWN_CODES = [
  "approval-expired",
  "adjustment-already-decided",
  "adjustment-exceeds-balance",
  "charge-not-adjustable",
  "charge-has-adjustments",
  "posting-accounts-incomplete",
] as const;

/**
 * Sorts a failed write of the adjustments. The person who requested an adjustment cannot decide it (`self-approval-forbidden`), which has its own text;
 * each business code of the cut (an expired request, one already decided, an amount above what is outstanding, a charge that no longer admits adjustments,
 * a ledger with no adjustments account) has the message of its code; the field errors of a 400 go to the fields of the form, the nested amount to the
 * amount field; and every other code goes through the shared classifier.
 */
export function classifyAdjustmentFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind !== "problem") return classifyOrganizationFailure(result);
  const { code, errors, traceId } = result.problem;
  const trace = traceId === undefined ? {} : { traceId };
  if (code === "self-approval-forbidden") return { kind: "message", key: "charges.adjustment.errors.selfApproval", ...trace };
  if ((OWN_CODES as readonly string[]).includes(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  if (code === "validation-failed" && errors.length > 0) return { kind: "fields", errors: errors.map(fieldOf) };
  return classifyOrganizationFailure(result);
}

/** What a rejected write holds, as the failure a form or a dialog shows and whether the server may have done it (so the same intent is sent again). */
export function adjustmentFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyAdjustmentFailure(result), outcomeUnknown };
}
