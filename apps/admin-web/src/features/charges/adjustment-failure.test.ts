import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { adjustmentFailureOf, classifyAdjustmentFailure } from "./adjustment-failure.ts";

// How a refusal of the adjustments is sorted: the requester cannot decide their own request (with its own text), each business code of the cut has its
// message, the field errors of a 400 go to the fields of the form (the amount travels nested), the reason is worded as a bounded text, and a refusal that
// leaves the outcome unknown keeps the intent so the same key is sent again.
const problem = (code: string, status: number, errors: { field: string; reason: string }[] = []) =>
  ({ kind: "problem", problem: { status, code, errors, traceId: "t1" } }) as never;

describe("classifyAdjustmentFailure", () => {
  it("gives the self approval its own text and keeps the trace", () => {
    expect(classifyAdjustmentFailure(problem("self-approval-forbidden", 403))).toEqual({
      kind: "message",
      key: "charges.adjustment.errors.selfApproval",
      traceId: "t1",
    });
  });

  it.each([
    ["approval-expired", "problem.approvalExpired"],
    ["adjustment-exceeds-balance", "problem.adjustmentExceedsBalance"],
    ["charge-not-adjustable", "problem.chargeNotAdjustable"],
    ["adjustment-already-decided", "problem.adjustmentAlreadyDecided"],
    ["posting-accounts-incomplete", "problem.postingAccountsIncomplete"],
    ["idempotency-payload-mismatch", "problem.idempotencyPayloadMismatch"],
    ["forbidden", "problem.forbidden"],
    ["resource-not-found", "problem.notFound"],
  ] as const)("tells the %s refusal with %s, as a message of the form", (code, key) => {
    expect(classifyAdjustmentFailure(problem(code, 409))).toEqual({ kind: "message", key, traceId: "t1" });
  });

  it("sends the field errors to the fields of the form: the nested amount, and the reason as a bounded text", () => {
    const failure = classifyAdjustmentFailure(
      problem("validation-failed", 400, [
        { field: "amount.amount", reason: "pattern" },
        { field: "amount.amount", reason: "decimal-min" },
        { field: "reason", reason: "size" },
        { field: "reason", reason: "pattern" },
        { field: "chargeId", reason: "invalid" },
      ]),
    );

    expect(failure).toEqual({
      kind: "fields",
      errors: [
        { field: "amount", reason: "amount-format" },
        { field: "amount", reason: "amount-positive" },
        { field: "reason", reason: "cash-reason-length" },
        { field: "reason", reason: "cash-reason-control" },
        { field: "chargeId", reason: "invalid" },
      ],
    });
  });

  it("answers an unknown refusal and the network as the shared classifier does", () => {
    expect(classifyAdjustmentFailure({ kind: "network" })).toEqual({ kind: "message", key: "problem.network" });
    expect(classifyAdjustmentFailure(problem("internal-error", 500))).toEqual({ kind: "unexpected", traceId: "t1" });
  });
});

describe("adjustmentFailureOf", () => {
  it("is sure of a definite no and unsure of a network failure and a server failure", () => {
    expect(adjustmentFailureOf(new ApiFailure(problem("self-approval-forbidden", 403))).outcomeUnknown).toBe(false);
    expect(adjustmentFailureOf(new ApiFailure(problem("adjustment-already-decided", 409))).outcomeUnknown).toBe(false);
    expect(adjustmentFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(adjustmentFailureOf(new ApiFailure({ kind: "unexpected-response", status: 200 })).outcomeUnknown).toBe(true);
    expect(adjustmentFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
  });

  it("takes an error that is not a failure of the API as an unexpected one whose outcome is unknown", () => {
    expect(adjustmentFailureOf(new Error("boom"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});
