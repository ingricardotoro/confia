import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiFailureResult } from "../../shared/api/api-failure.ts";
import { classifyTransferFailure, transferFailureOf } from "./credit-transfer-failure.ts";

const problem = (code: string, status: number, errors: readonly { field: string; reason: string }[] = []): ApiFailureResult =>
  ({ kind: "problem", problem: { status, code, errors, traceId: "01J8Z4K2QF9P0X" } }) as ApiFailureResult;

describe("the failures of the transfers of credit", () => {
  it.each([
    ["self-approval-forbidden", 403, "charges.transfer.errors.selfApproval"],
    ["approval-expired", 409, "charges.transfer.errors.expired"],
    ["transfer-exceeds-available", 422, "problem.transferExceedsAvailable"],
    ["not-a-sibling", 422, "problem.notASibling"],
    ["credit-transferred", 409, "problem.creditTransferred"],
    ["credit-transfer-already-decided", 409, "problem.creditTransferAlreadyDecided"],
    ["idempotency-payload-mismatch", 422, "problem.idempotencyPayloadMismatch"],
  ] as const)("tells %s with its own message and keeps the trace id", (code, status, key) => {
    expect(classifyTransferFailure(problem(code, status))).toEqual({ kind: "message", key, traceId: "01J8Z4K2QF9P0X" });
  });

  it("sends the field errors of a 400 to the fields of the form, with the bounded texts", () => {
    expect(
      classifyTransferFailure(
        problem("validation-failed", 400, [
          { field: "reason", reason: "size" },
          { field: "reason", reason: "pattern" },
          { field: "amount.amount", reason: "pattern" },
          { field: "toStudentId", reason: "invalid" },
        ]),
      ),
    ).toEqual({
      kind: "fields",
      errors: [
        { field: "reason", reason: "cash-reason-length" },
        { field: "reason", reason: "cash-reason-control" },
        { field: "amount", reason: "amount-format" },
        { field: "sibling", reason: "required" },
      ],
    });
  });

  it("leaves every other code to the shared classifier", () => {
    expect(classifyTransferFailure(problem("forbidden", 403))).toMatchObject({ kind: "message", key: "problem.forbidden" });
    expect(classifyTransferFailure({ kind: "network" })).toMatchObject({ kind: "message", key: "problem.network" });
  });

  it("keeps the intent when the outcome is unknown and renews it after a definite refusal", () => {
    expect(transferFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(transferFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
    expect(transferFailureOf(new ApiFailure(problem("transfer-exceeds-available", 422))).outcomeUnknown).toBe(false);
    expect(transferFailureOf(new Error("boom"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});
