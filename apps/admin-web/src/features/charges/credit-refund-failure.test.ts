import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiFailureResult } from "../../shared/api/api-failure.ts";
import { classifyRefundFailure, refundFailureOf } from "./credit-refund-failure.ts";

const problem = (code: string, status: number, errors: readonly { field: string; reason: string }[] = []): ApiFailureResult =>
  ({ kind: "problem", problem: { status, code, errors, traceId: "01J8Z4K2QF9P0X" } }) as ApiFailureResult;

describe("the failures of the refunds of credit", () => {
  it.each([
    ["self-approval-forbidden", 403, "charges.refund.errors.selfApproval"],
    ["approval-expired", 409, "charges.refund.errors.expired"],
    ["cash-session-not-open", 409, "charges.refund.errors.cashSessionNotOpen"],
    ["cash-expected-negative", 409, "charges.refund.errors.cashExpectedNegative"],
    ["refund-exceeds-available", 422, "problem.refundExceedsAvailable"],
    ["not-a-guardian-of-student", 422, "problem.notAGuardianOfStudent"],
    ["credit-refunded", 409, "problem.creditRefunded"],
    ["credit-refund-already-decided", 409, "problem.creditRefundAlreadyDecided"],
    ["credit-refund-not-approved", 409, "problem.creditRefundNotApproved"],
    ["posting-accounts-incomplete", 409, "problem.postingAccountsIncomplete"],
    ["idempotency-payload-mismatch", 422, "problem.idempotencyPayloadMismatch"],
  ] as const)("tells %s with its own message and keeps the trace id", (code, status, key) => {
    expect(classifyRefundFailure(problem(code, status))).toEqual({ kind: "message", key, traceId: "01J8Z4K2QF9P0X" });
  });

  it("sends the field errors of a 400 to the fields of the forms, with the bounded texts", () => {
    expect(
      classifyRefundFailure(
        problem("validation-failed", 400, [
          { field: "reason", reason: "size" },
          { field: "reason", reason: "pattern" },
          { field: "amount.amount", reason: "pattern" },
          { field: "guardianId", reason: "invalid" },
          { field: "reference", reason: "size" },
          { field: "bankName", reason: "pattern" },
        ]),
      ),
    ).toEqual({
      kind: "fields",
      errors: [
        { field: "reason", reason: "cash-reason-length" },
        { field: "reason", reason: "cash-reason-control" },
        { field: "amount", reason: "amount-format" },
        { field: "guardian", reason: "required" },
        { field: "reference", reason: "reference-length" },
        { field: "bankName", reason: "cash-reason-control" },
      ],
    });
  });

  it("leaves every other code to the shared classifier", () => {
    expect(classifyRefundFailure(problem("forbidden", 403))).toMatchObject({ kind: "message", key: "problem.forbidden" });
    expect(classifyRefundFailure({ kind: "network" })).toMatchObject({ kind: "message", key: "problem.network" });
  });

  it("keeps the intent when the outcome is unknown and renews it after a definite refusal", () => {
    expect(refundFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(refundFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
    expect(refundFailureOf(new ApiFailure(problem("refund-exceeds-available", 422))).outcomeUnknown).toBe(false);
    expect(refundFailureOf(new Error("boom"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});
