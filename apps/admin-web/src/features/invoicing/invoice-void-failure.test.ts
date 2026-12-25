import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiProblem } from "../../shared/api/problem.ts";
import { INVOICE_VOID_STALE_CODES, invoiceVoidFailureOf } from "./invoice-void-failure.ts";

const problemOf = (code: ApiProblem["code"], status: number, errors: ApiProblem["errors"] = []) =>
  new ApiFailure({ kind: "problem", problem: { status, code, errors, traceId: "trace-1" } });

describe("how a refused void is told", () => {
  it.each([
    ["fiscal-document-already-voided", 409, "problem.fiscalDocumentAlreadyVoided"],
    ["invoice-has-credit-notes", 409, "problem.invoiceHasCreditNotes"],
    ["invoice-void-window-closed", 409, "problem.invoiceVoidWindowClosed"],
    ["invoice-void-request-pending", 409, "problem.invoiceVoidRequestPending"],
    ["invoice-void-request-already-decided", 409, "problem.invoiceVoidRequestAlreadyDecided"],
    ["invoice-void-request-expired", 409, "problem.invoiceVoidRequestExpired"],
    ["invoice-void-reason-invalid", 422, "problem.invoiceVoidReasonInvalid"],
    ["invoice-void-issuer-cannot-decide", 403, "problem.invoiceVoidIssuerCannotDecide"],
    ["invoice-void-requester-cannot-decide", 403, "problem.invoiceVoidRequesterCannotDecide"],
    ["idempotency-payload-mismatch", 422, "problem.idempotencyPayloadMismatch"],
  ] as const)("tells %s with its own message and the trace id, as a definite no", (code, status, key) => {
    const { failure, outcomeUnknown } = invoiceVoidFailureOf(problemOf(code, status));
    expect(failure).toMatchObject({ kind: "message", traceId: "trace-1" });
    expect(failure.kind === "message" ? failure.key : "").toBe(key);
    expect(outcomeUnknown).toBe(false);
  });

  it("puts the errors of the explanation under its field with the reasons the form knows", () => {
    const { failure } = invoiceVoidFailureOf(
      problemOf("validation-failed", 400, [
        { field: "reasonText", reason: "size" },
        { field: "reasonText", reason: "pattern" },
        { field: "reason", reason: "not-null" },
      ]),
    );
    expect(failure).toEqual({
      kind: "fields",
      errors: [
        { field: "reasonText", reason: "cash-reason-length" },
        { field: "reasonText", reason: "cash-reason-control" },
        { field: "reason", reason: "required" },
      ],
    });
  });

  it("treats the network, an unreadable answer and a 5xx as an unknown outcome, so the same key is sent again", () => {
    expect(invoiceVoidFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(invoiceVoidFailureOf(new ApiFailure({ kind: "unexpected-response", status: 200 } as never)).outcomeUnknown).toBe(true);
    expect(invoiceVoidFailureOf(problemOf("internal-error", 500)).outcomeUnknown).toBe(true);
    expect(invoiceVoidFailureOf(new Error("boom")).outcomeUnknown).toBe(true);
  });

  it("reads again what the screen shows when the answer says it is no longer as the screen assumed", () => {
    expect([...INVOICE_VOID_STALE_CODES].sort()).toEqual([
      "fiscal-document-already-voided",
      "invoice-has-credit-notes",
      "invoice-void-request-already-decided",
      "invoice-void-request-expired",
      "invoice-void-request-pending",
      "resource-not-found",
    ]);
  });
});
