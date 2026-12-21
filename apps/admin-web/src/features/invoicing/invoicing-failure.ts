import { ApiFailure, type ApiFailureResult } from "../../shared/api/api-failure.ts";
import { PROBLEM_KEYS } from "../../shared/api/problem-keys.ts";
import type { AccessFailure } from "../../shared/forms/access-failure.ts";
import { classifyOrganizationFailure } from "../../shared/resource-screen/resource-failure.ts";

/**
 * Sorts a failed write of a CAI range. The registrant cannot activate their own range (`self-approval-forbidden`), with a text of the
 * ranges; an overlap belongs to the first number of the form; the other three business codes of the ranges are told in the dialog with
 * their own message. Everything else goes through the shared classifier (the field errors of a 400, a refusal, a missing range).
 */
export function classifyCaiRangeFailure(result: ApiFailureResult): AccessFailure {
  if (result.kind === "problem") {
    const { code, traceId } = result.problem;
    const trace = traceId === undefined ? {} : { traceId };
    if (code === "self-approval-forbidden") return { kind: "message", key: "invoicing.errors.selfApproval", ...trace };
    if (code === "cai-range-overlap") return { kind: "fields", errors: [{ field: "rangeFrom", reason: "cai-range-overlap" }] };
    if (code === "cai-range-active-exists" || code === "cai-range-expired" || code === "invalid-cai-range-state") {
      return { kind: "message", key: PROBLEM_KEYS[code], ...trace };
    }
  }
  const general = classifyOrganizationFailure(result);
  if (general.kind !== "fields" || result.kind !== "problem") return general;
  // The shared classifier words the size of a reason for the withdrawal of an enrollment (3 to 500); the reason of a suspension is up to 500 and
  // has the generic words. It keeps the order of the errors, so each one is read beside the error the server sent.
  const sent = result.problem.errors;
  return {
    kind: "fields",
    errors: general.errors.map((error, index) => {
      const original = sent[index];
      if (original?.field !== "reason") return error;
      if (original.reason === "size") return { field: "reason", reason: "too-long" };
      if (original.reason === "pattern") return { field: "reason", reason: "format" };
      return error;
    }),
  };
}

/** What a rejected write holds, as the failure a form or a dialog shows. */
export const caiRangeFailureOf = (error: unknown): AccessFailure => (error instanceof ApiFailure ? classifyCaiRangeFailure(error.result) : { kind: "unexpected" });
