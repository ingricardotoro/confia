import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/** The business codes of the transfers that have the text of their own code in the shared catalog. */
const OWN_CODES = ["transfer-exceeds-available", "not-a-sibling", "credit-transfer-already-decided", "credit-transferred", "idempotency-payload-mismatch"] as const;

/** The codes whose general text speaks of another thing (a payment, a charge), so the transfer says it its own way. */
const TRANSFER_MESSAGES = {
  "self-approval-forbidden": "charges.transfer.errors.selfApproval",
  "approval-expired": "charges.transfer.errors.expired",
} as const;

/** The nested field names of a 400, so the error lands under the control the form has. */
function fieldOf(error: { readonly field: string; readonly reason: string }): { readonly field: string; readonly reason: string } {
  if (error.field === "reason" && error.reason === "size") return { field: "reason", reason: "cash-reason-length" };
  if (error.field === "reason" && error.reason === "pattern") return { field: "reason", reason: "cash-reason-control" };
  if (error.field === "amount.amount") return { field: "amount", reason: error.reason === "pattern" ? "amount-format" : error.reason };
  if (error.field === "toStudentId") return { field: "sibling", reason: "required" };
  return error;
}

/**
 * Sorts a failed write of the transfers. The person who requested a transfer cannot decide it (`self-approval-forbidden`); an amount that the credit or the
 * debt of the sibling no longer reaches, a student who is not a sibling, a request decided meanwhile or one that expired each have their own text; the field
 * errors of a 400 go to their fields; every other code goes through the shared classifier, which keeps the trace id.
 */
export function classifyTransferFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind !== "problem") return classifyOrganizationFailure(result);
  const { code, errors, traceId } = result.problem;
  const trace = traceId === undefined ? {} : { traceId };
  if (code in TRANSFER_MESSAGES) return { kind: "message", key: TRANSFER_MESSAGES[code as keyof typeof TRANSFER_MESSAGES], ...trace };
  if ((OWN_CODES as readonly string[]).includes(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  if (code === "validation-failed" && errors.length > 0) return { kind: "fields", errors: errors.map(fieldOf) };
  return classifyOrganizationFailure(result);
}

/** What a rejected write holds, as the failure a dialog shows and whether the server may have done it (so the same intent is sent again). */
export function transferFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyTransferFailure(result), outcomeUnknown };
}
