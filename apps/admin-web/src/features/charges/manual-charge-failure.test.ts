import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { classifyManualChargeFailure, manualChargeFailureOf } from "./manual-charge-failure.ts";

// How a refusal of the manual charges is sorted: the requester cannot decide their own request (with its own text), each business code of the cut has its
// message, the field errors of a 400 go to the fields of the form (the amount travels nested), the reason is worded as a bounded text, and a refusal that
// leaves the outcome unknown keeps the intent so the same key is sent again.
const problem = (code: string, status: number, errors: { field: string; reason: string }[] = []) =>
  ({ kind: "problem", problem: { status, code, errors, traceId: "t1" } }) as never;

describe("classifyManualChargeFailure", () => {
  it("gives the self approval its own text and keeps the trace", () => {
    expect(classifyManualChargeFailure(problem("self-approval-forbidden", 403))).toEqual({
      kind: "message",
      key: "charges.manualCharge.errors.selfApproval",
      traceId: "t1",
    });
  });

  it.each([
    ["approval-expired", "problem.approvalExpired"],
    ["manual-charge-already-decided", "problem.manualChargeAlreadyDecided"],
    ["manual-charge-terms-changed", "problem.manualChargeTermsChanged"],
    ["manual-charge-tax-unavailable", "problem.manualChargeTaxUnavailable"],
    ["student-not-enrolled", "problem.studentNotEnrolled"],
    ["inactive-reference", "problem.inactiveReference"],
    ["posting-accounts-incomplete", "problem.postingAccountsIncomplete"],
    ["idempotency-payload-mismatch", "problem.idempotencyPayloadMismatch"],
    ["forbidden", "problem.forbidden"],
    ["resource-not-found", "problem.notFound"],
  ] as const)("tells the %s refusal with %s, as a message of the form", (code, key) => {
    expect(classifyManualChargeFailure(problem(code, 409))).toEqual({ kind: "message", key, traceId: "t1" });
  });

  it("sends the field errors to the fields of the form: the nested amount, the reason as a bounded text, and the rest as they come", () => {
    const failure = classifyManualChargeFailure(
      problem("validation-failed", 400, [
        { field: "amount.amount", reason: "pattern" },
        { field: "amount.currency", reason: "invalid" },
        { field: "reason", reason: "size" },
        { field: "dueOn", reason: "invalid" },
        { field: "periodStart", reason: "invalid" },
      ]),
    );

    expect(failure).toEqual({
      kind: "fields",
      errors: [
        { field: "amount", reason: "amount-format" },
        { field: "currency", reason: "invalid" },
        { field: "reason", reason: "cash-reason-length" },
        { field: "dueOn", reason: "invalid" },
        { field: "periodStart", reason: "invalid" },
      ],
    });
  });

  it("words a reason with control characters, and an amount that is not positive, as their own texts", () => {
    expect(
      classifyManualChargeFailure(
        problem("validation-failed", 400, [
          { field: "reason", reason: "pattern" },
          { field: "amount.amount", reason: "decimal-min" },
        ]),
      ),
    ).toEqual({
      kind: "fields",
      errors: [
        { field: "reason", reason: "cash-reason-control" },
        { field: "amount", reason: "amount-positive" },
      ],
    });
  });

  it("answers an unknown refusal and the network as the shared classifier does", () => {
    expect(classifyManualChargeFailure({ kind: "network" })).toEqual({ kind: "message", key: "problem.network" });
    expect(classifyManualChargeFailure(problem("internal-error", 500))).toEqual({ kind: "unexpected", traceId: "t1" });
  });
});

describe("manualChargeFailureOf", () => {
  it("is sure of a definite no and unsure of a network failure and a server failure", () => {
    expect(manualChargeFailureOf(new ApiFailure(problem("self-approval-forbidden", 403))).outcomeUnknown).toBe(false);
    expect(manualChargeFailureOf(new ApiFailure(problem("manual-charge-already-decided", 409))).outcomeUnknown).toBe(false);
    expect(manualChargeFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(manualChargeFailureOf(new ApiFailure({ kind: "unexpected-response", status: 200 })).outcomeUnknown).toBe(true);
    expect(manualChargeFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
  });

  it("takes an error that is not a failure of the API as an unexpected one whose outcome is unknown", () => {
    expect(manualChargeFailureOf(new Error("boom"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});
