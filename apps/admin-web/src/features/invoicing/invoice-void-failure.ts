import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/** The business codes of the void of an invoice, each with the text of its own code: nothing is told with a generic error. */
const OWN_CODES: ReadonlySet<string> = new Set([
  "fiscal-document-already-voided",
  "invoice-has-credit-notes",
  "invoice-void-window-closed",
  "invoice-void-request-pending",
  "invoice-void-request-already-decided",
  "invoice-void-request-expired",
  "invoice-void-reason-invalid",
  "invoice-void-issuer-cannot-decide",
  "invoice-void-requester-cannot-decide",
]);

/** What a refusal leaves out of date on screen: the invoice and its requests (their state, who decided) are read again. */
export const INVOICE_VOID_STALE_CODES: ReadonlySet<string> = new Set([
  "fiscal-document-already-voided",
  "invoice-has-credit-notes",
  "invoice-void-request-pending",
  "invoice-void-request-already-decided",
  "invoice-void-request-expired",
  "resource-not-found",
]);

/** The field and the reason of an error of a 400, so it lands under the control the form has and reads as the form's own check does. */
function fieldOf(error: { readonly field: string; readonly reason: string }): { readonly field: string; readonly reason: string } {
  if (error.field === "reasonText" && error.reason === "size") return { field: "reasonText", reason: "cash-reason-length" };
  if (error.field === "reasonText" && error.reason === "pattern") return { field: "reasonText", reason: "cash-reason-control" };
  if (error.field === "reason" && error.reason !== "required") return { field: "reason", reason: "required" };
  return error;
}

/**
 * Sorts a failed write of the void of an invoice (the request, the approval or the rejection). Each of the nine refusals of the endpoints has its own message
 * (the one who issued the invoice and the one who asked cannot decide; a request already decided or expired; an invoice already voided, with credit notes or
 * past the day of its issuance; one request waiting at a time; an invalid reason), the field errors of a 400 go under the explanation, and the rest (the same
 * key with another request, a missing permission, a missing invoice) goes through the shared classifier.
 */
export function classifyInvoiceVoidFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind !== "problem") return classifyOrganizationFailure(result);
  const { code, errors, traceId } = result.problem;
  const trace = traceId === undefined ? {} : { traceId };
  if (OWN_CODES.has(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
  if (code === "validation-failed" && errors.length > 0) return { kind: "fields", errors: errors.map(fieldOf) };
  return classifyOrganizationFailure(result);
}

/** What a rejected write holds, as the failure the dialog shows and whether the server may have done it (so the same intent is sent again). */
export function invoiceVoidFailureOf(error: unknown): DecisionFailure {
  if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
  const { result } = error;
  // The network failed, the answer made no sense, or the server failed: it may or may not have done the write. Any other answer is a definite no.
  const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
  return { failure: classifyInvoiceVoidFailure(result), outcomeUnknown };
}
