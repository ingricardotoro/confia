import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiFailureResult } from "../../shared/api/api-failure.ts";
import { classifyReversalFailure, reversalFailureOf } from "./reversal-failure.ts";

const problem = (code: string, status: number, errors: { field: string; reason: string }[] = []): ApiFailureResult =>
  ({ kind: "problem", problem: { status, code, errors, traceId: "01J8Z4K2QF9P0X" } }) as ApiFailureResult;

describe("the failures of the reversals", () => {
  it.each([
    ["self-approval-forbidden", 403, "payments.reversal.errors.selfApproval"],
    ["cash-session-not-open", 409, "payments.reversal.errors.cashSessionNotOpen"],
    ["cash-expected-negative", 409, "payments.reversal.errors.cashExpectedNegative"],
    ["approval-expired", 409, "payments.reversal.errors.expired"],
    ["payment-not-reversible", 409, "problem.paymentNotReversible"],
    ["payment-reversal-pending", 409, "problem.paymentReversalPending"],
    ["payment-reversal-already-decided", 409, "problem.paymentReversalAlreadyDecided"],
    ["credit-transferred", 409, "problem.creditTransferred"],
    ["credit-refunded", 409, "problem.creditRefunded"],
  ] as const)("tells %s with its own message and keeps the trace id", (code, status, key) => {
    expect(classifyReversalFailure(problem(code, status))).toEqual({ kind: "message", key, traceId: "01J8Z4K2QF9P0X" });
  });

  it("sends the field errors of the reason to the reason field, with the bounded texts", () => {
    expect(classifyReversalFailure(problem("validation-failed", 400, [{ field: "reason", reason: "size" }, { field: "reason", reason: "pattern" }]))).toEqual({
      kind: "fields",
      errors: [
        { field: "reason", reason: "cash-reason-length" },
        { field: "reason", reason: "cash-reason-control" },
      ],
    });
  });

  it("sends every other answer through the shared classifier", () => {
    expect(classifyReversalFailure({ kind: "network" }).kind).toBe("message");
    expect(classifyReversalFailure(problem("forbidden", 403)).kind).toBe("message");
  });

  it("says the outcome is unknown after a network failure, a server failure or an answer that made no sense, and known after a refusal", () => {
    expect(reversalFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(reversalFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
    expect(reversalFailureOf(new ApiFailure(problem("payment-reversal-pending", 409))).outcomeUnknown).toBe(false);
    expect(reversalFailureOf(new Error("boom"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});
