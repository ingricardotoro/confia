import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/** The business codes of the issuance of an invoice, each with the text of its own code: nothing is told with a generic error. */
const ISSUANCE_CODES: ReadonlySet<string> = new Set([
  "payment-not-invoiceable",
  "payment-already-invoiced",
  "no-active-cai-range",
  "cai-range-exhausted",
  "cai-range-deadline-passed",
  "invoice-receiver-missing",
  "payment-nothing-to-invoice",
]);

/**
 * Sorts a failed issuance of an invoice. Every refusal of the server has its own message (a payment that is not confirmed, one that already has an
 * invoice, no active range for the emission point, a range with no numbers left or past its deadline, no receiver to address the invoice to, a payment with
 * nothing applied to bill); the same key with another request, a missing permission and the rest go through the shared classifier. The body has no field
 * the person can fix (the payment and the emission point are chosen, not typed), so the field errors of a 400 are told as one message.
 */
export function classifyInvoiceFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind === "problem") {
    const { code, traceId } = result.problem;
    const trace = traceId === undefined ? {} : { traceId };
    if (ISSUANCE_CODES.has(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
    if (code === "validation-failed") return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  }
  return classifyOrganizationFailure(result);
}

/** What a rejected issuance holds, as the failure the dialog shows and whether the server may have done it (so the same intent is sent again). */
export function invoiceFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have issued it. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyInvoiceFailure(result), outcomeUnknown };
}
