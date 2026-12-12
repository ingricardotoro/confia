import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiFailureResult } from "../../shared/api/api-failure.ts";
import { classifyCreditFailure, creditFailureOf } from "./credit-failure.ts";

const problem = (code: string, status: number): ApiFailureResult =>
  ({ kind: "problem", problem: { status, code, errors: [], traceId: "01J8Z4K2QF9P0X" } }) as ApiFailureResult;

describe("the failures of the application of credit", () => {
  it.each([
    ["nothing-to-apply", 422, "problem.nothingToApply"],
    ["idempotency-payload-mismatch", 422, "problem.idempotencyPayloadMismatch"],
  ] as const)("tells %s with its own message and keeps the trace id", (code, status, key) => {
    expect(classifyCreditFailure(problem(code, status))).toEqual({ kind: "message", key, traceId: "01J8Z4K2QF9P0X" });
  });

  it("keeps the intent when the outcome is unknown and renews it after a definite refusal", () => {
    expect(creditFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(creditFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
    expect(creditFailureOf(new ApiFailure(problem("nothing-to-apply", 422))).outcomeUnknown).toBe(false);
    expect(creditFailureOf(new Error("boom"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});
