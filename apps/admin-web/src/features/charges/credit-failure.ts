import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/**
 * Sorts a failed application of credit. `nothing-to-apply` (the credit or the open charges are gone since the preview) has its own text; the same key with
 * another body (`idempotency-payload-mismatch`) and every other code go through the shared classifier, which keeps the trace id.
 */
export function classifyCreditFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind === "problem" && result.problem.code === "nothing-to-apply") {
    const { traceId } = result.problem;
    return { kind: "message", key: PROBLEM_KEYS["nothing-to-apply"], ...(traceId === undefined ? {} : { traceId }) };
  }
  return classifyOrganizationFailure(result);
}

/** What a rejected application holds, as the failure the dialog shows and whether the server may have done it (so the same intent is sent again). */
export function creditFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyCreditFailure(result), outcomeUnknown };
}
