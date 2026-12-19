import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiProblem } from "../../shared/api/problem.ts";
import { caiRangeFailureOf } from "./invoicing-failure.ts";

const problemOf = (code: ApiProblem["code"], status: number, errors: ApiProblem["errors"] = []) =>
  new ApiFailure({ kind: "problem", problem: { status, code, errors, traceId: "trace-1" } });

describe("how a failed write of a CAI range is told", () => {
  it("tells the registrant that they cannot activate their own range, with the text of the ranges", () => {
    expect(caiRangeFailureOf(problemOf("self-approval-forbidden", 403))).toEqual({ kind: "message", key: "invoicing.errors.selfApproval", traceId: "trace-1" });
  });

  it("puts an overlap under the first number, so the person sees which numbers to change", () => {
    expect(caiRangeFailureOf(problemOf("cai-range-overlap", 409))).toEqual({ kind: "fields", errors: [{ field: "rangeFrom", reason: "cai-range-overlap" }] });
  });

  it.each([
    ["cai-range-active-exists", "problem.caiRangeActiveExists"],
    ["cai-range-expired", "problem.caiRangeExpired"],
    ["invalid-cai-range-state", "problem.invalidCaiRangeState"],
  ] as const)("tells %s in the dialog with its own message and the trace id", (code, key) => {
    expect(caiRangeFailureOf(problemOf(code, 409))).toEqual({ kind: "message", key, traceId: "trace-1" });
  });

  it("sends the field errors of a 400 to their fields, with the reason of a suspension worded as a bounded text", () => {
    expect(caiRangeFailureOf(problemOf("validation-failed", 400, [{ field: "reason", reason: "size" }]))).toEqual({
      kind: "fields",
      errors: [{ field: "reason", reason: "too-long" }],
    });
    expect(caiRangeFailureOf(problemOf("validation-failed", 400, [{ field: "reason", reason: "pattern" }, { field: "cai", reason: "pattern" }]))).toEqual({
      kind: "fields",
      errors: [
        { field: "reason", reason: "format" },
        { field: "cai", reason: "pattern" },
      ],
    });
  });

  it("keeps the shared messages for a refusal that is not about the ranges", () => {
    expect(caiRangeFailureOf(problemOf("forbidden", 403))).toEqual({ kind: "message", key: "problem.forbidden", traceId: "trace-1" });
    expect(caiRangeFailureOf(problemOf("resource-not-found", 404))).toEqual({ kind: "message", key: "problem.notFound", traceId: "trace-1" });
  });

  it("tells an error that is not an API failure as unexpected", () => {
    expect(caiRangeFailureOf(new Error("boom"))).toEqual({ kind: "unexpected" });
  });
});
