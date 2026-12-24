import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import type { DecisionFailure } from "../../shared/forms/use-decision-intent.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";
import { lineFieldOf } from "./credit-note-model.ts";

/** The business codes of the issuance of a credit note, each with the text of its own code: nothing is told with a generic error. */
const OWN_CODES: ReadonlySet<string> = new Set([
  "credit-note-exceeds-uncredited",
  "credit-note-reason-required",
  "credit-note-same-actor",
  "credit-note-invoice-voided",
  "credit-note-exceeds-charge-posting",
  "credit-note-students-differ",
  "invalid-fiscal-document",
]);

/** What a refusal leaves out of date on screen: the invoice (what is left of each line, its state) is read again. */
export const CREDIT_NOTE_STALE_CODES: ReadonlySet<string> = new Set(["credit-note-exceeds-uncredited", "credit-note-invoice-voided", "resource-not-found"]);

const LINE_FIELD = /^lines\[(\d+)\]/;

/**
 * Sorts a failed issuance of a credit note. Each of the six refusals of the endpoint (and the fiscal document the server finds invalid) has its own message; no
 * active range is worded for credit notes, not for invoices; the rest (the same key with another request, a missing permission, a missing invoice) goes through
 * the shared classifier. The field errors of a 400 land on the line they were sent for: `sentFields` are the fields of the lines in the order of the request.
 */
export function classifyCreditNoteFailure(result: ApiFailureResult, sentFields: readonly string[]): AccessFailure {
  if (result.kind === "problem") {
    const { code, traceId } = result.problem;
    const trace = traceId === undefined ? {} : { traceId };
    if (OWN_CODES.has(code)) return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
    if (code === "no-active-cai-range") return { kind: "message", key: "invoicing.creditNotes.errors.noActiveRange", ...trace };
    if (code === "validation-failed" && result.problem.errors.length > 0) {
      return {
        kind: "fields",
        errors: result.problem.errors.map((error) => {
          const index = LINE_FIELD.exec(error.field)?.[1];
          if (index !== undefined) return { field: sentFields[Number(index)] ?? error.field, reason: error.reason === "required" ? "required" : "amount-format" };
          if (error.field === "reasonText") return { field: "reasonText", reason: error.reason === "size" ? "too-long" : error.reason === "pattern" ? "cash-reason-control" : error.reason };
          return error;
        }),
      };
    }
  }
  return classifyOrganizationFailure(result);
}

/** What a rejected issuance holds, as the failure the dialog shows and whether the server may have done it (so the same intent is sent again). */
export const creditNoteFailureOf =
  (sentFields: readonly string[]) =>
  (error: unknown): DecisionFailure => {
    if (!(error instanceof ApiFailure)) return { failure: { kind: "unexpected" }, outcomeUnknown: true };
    const { result } = error;
    // The network failed, the answer made no sense, or the server failed: it may or may not have issued it. Any other answer is a definite no.
    const outcomeUnknown = result.kind === "network" || result.kind === "unexpected-response" || result.problem.status >= 500;
    return { failure: classifyCreditNoteFailure(result, sentFields), outcomeUnknown };
  };

/** The field of each line of the invoice that was sent, in the order of the request. */
export const sentFieldsOf = (lineNumbers: readonly number[]): readonly string[] => lineNumbers.map(lineFieldOf);
