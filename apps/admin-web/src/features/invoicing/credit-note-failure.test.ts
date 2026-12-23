import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiProblem } from "../../shared/api/problem.ts";
import { creditNoteFailureOf, CREDIT_NOTE_STALE_CODES } from "./credit-note-failure.ts";
import { lineFieldOf } from "./credit-note-model.ts";

const problemOf = (code: ApiProblem["code"], status: number, errors: ApiProblem["errors"] = []) =>
  new ApiFailure({ kind: "problem", problem: { status, code, errors, traceId: "trace-1" } });
const SENT = [lineFieldOf(2), lineFieldOf(5)];

describe("how a refused credit note is told", () => {
  it.each([
    ["credit-note-exceeds-uncredited", 422, "problem.creditNoteExceedsUncredited"],
    ["credit-note-reason-required", 422, "problem.creditNoteReasonRequired"],
    ["credit-note-same-actor", 403, "problem.creditNoteSameActor"],
    ["credit-note-invoice-voided", 409, "problem.creditNoteInvoiceVoided"],
    ["credit-note-exceeds-charge-posting", 409, "problem.creditNoteExceedsChargePosting"],
    ["credit-note-students-differ", 409, "problem.creditNoteStudentsDiffer"],
    ["invalid-fiscal-document", 422, "problem.invalidFiscalDocument"],
    ["no-active-cai-range", 409, "invoicing.creditNotes.errors.noActiveRange"],
    ["idempotency-payload-mismatch", 422, "problem.idempotencyPayloadMismatch"],
  ] as const)("tells %s with its own message and the trace id, as a definite no", (code, status, key) => {
    const { failure, outcomeUnknown } = creditNoteFailureOf(SENT)(problemOf(code, status));
    expect(failure).toMatchObject({ kind: "message", traceId: "trace-1" });
    expect(failure.kind === "message" ? failure.key : "").toBe(key);
    expect(outcomeUnknown).toBe(false);
  });

  it("puts the amount error of a line under the line it was sent for", () => {
    const { failure } = creditNoteFailureOf(SENT)(problemOf("validation-failed", 400, [{ field: "lines[1].amount.amount", reason: "pattern" }, { field: "reasonText", reason: "size" }]));
    expect(failure).toEqual({
      kind: "fields",
      errors: [
        { field: lineFieldOf(5), reason: "amount-format" },
        { field: "reasonText", reason: "too-long" },
      ],
    });
  });

  it("treats the network, an unreadable answer and a 5xx as an unknown outcome, so the same key is sent again", () => {
    expect(creditNoteFailureOf(SENT)(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(creditNoteFailureOf(SENT)(new ApiFailure({ kind: "unexpected-response", status: 200 } as never)).outcomeUnknown).toBe(true);
    expect(creditNoteFailureOf(SENT)(problemOf("internal-error", 500)).outcomeUnknown).toBe(true);
    expect(creditNoteFailureOf(SENT)(new Error("boom")).outcomeUnknown).toBe(true);
  });

  it("reads again the invoice when the answer says it is no longer as the screen assumed", () => {
    expect([...CREDIT_NOTE_STALE_CODES].sort()).toEqual(["credit-note-exceeds-uncredited", "credit-note-invoice-voided", "resource-not-found"]);
  });
});
