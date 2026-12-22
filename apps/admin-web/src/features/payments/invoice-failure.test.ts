import { describe, expect, it } from "vitest";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import type { ApiProblem } from "../../shared/api/problem.ts";
import { caiRange } from "../../test/contract-responses.ts";
import { classifyInvoiceFailure, invoiceFailureOf } from "./invoice-failure.ts";
import { emissionPointsOf } from "./invoice-model.ts";

// The sorting of a failed issuance of an invoice: every refusal of the server has the text of its own code, the 400 of a body the person cannot fix is one message, the network and the
// server failing leave the outcome unknown (so the same Idempotency-Key is sent again), and a definite answer does not. And the emission points: only active ranges of invoices.
const problem = (code: ApiProblem["code"], status: number, traceId?: string) => ({ kind: "problem" as const, problem: { status, code, errors: [], ...(traceId === undefined ? {} : { traceId }) } });

describe("classifyInvoiceFailure", () => {
  it.each([
    ["payment-not-invoiceable", "problem.paymentNotInvoiceable"],
    ["payment-already-invoiced", "problem.paymentAlreadyInvoiced"],
    ["no-active-cai-range", "problem.noActiveCaiRange"],
    ["cai-range-exhausted", "problem.caiRangeExhausted"],
    ["cai-range-deadline-passed", "problem.caiRangeDeadlinePassed"],
    ["invoice-receiver-missing", "problem.invoiceReceiverMissing"],
    ["payment-nothing-to-invoice", "problem.paymentNothingToInvoice"],
  ] as const)("tells %s with the text of its own code and the trace id", (code, key) => {
    expect(classifyInvoiceFailure(problem(code, 409, "01J8"))).toEqual({ kind: "message", key, traceId: "01J8" });
  });

  it("tells a 400 with fields as one message, since the body has nothing the person can fix", () => {
    const result = { kind: "problem" as const, problem: { status: 400, code: "validation-failed" as const, errors: [{ field: "emissionPointCode", reason: "pattern" }] } };

    expect(classifyInvoiceFailure(result)).toEqual({ kind: "message", key: "problem.notProcessed" });
  });

  it("leaves the rest to the shared classifier, such as the same key with another request and a missing permission", () => {
    expect(classifyInvoiceFailure(problem("idempotency-payload-mismatch", 422))).toMatchObject({ kind: "message", key: "problem.idempotencyPayloadMismatch" });
    expect(classifyInvoiceFailure(problem("forbidden", 403))).toMatchObject({ kind: "message", key: "problem.forbidden" });
  });
});

describe("invoiceFailureOf", () => {
  it("does not know the outcome when the network fails, the answer makes no sense or the server fails, and knows it for a definite answer", () => {
    expect(invoiceFailureOf(new ApiFailure({ kind: "network" })).outcomeUnknown).toBe(true);
    expect(invoiceFailureOf(new ApiFailure({ kind: "unexpected-response", status: 200 })).outcomeUnknown).toBe(true);
    expect(invoiceFailureOf(new ApiFailure(problem("internal-error", 500))).outcomeUnknown).toBe(true);
    expect(invoiceFailureOf(new ApiFailure(problem("no-active-cai-range", 409))).outcomeUnknown).toBe(false);
    expect(invoiceFailureOf(new Error("x"))).toEqual({ failure: { kind: "unexpected" }, outcomeUnknown: true });
  });
});

describe("emissionPointsOf", () => {
  it("keeps only the active ranges that number invoices, with the codes and the CAI the server sent", () => {
    const points = emissionPointsOf([
      caiRange({ id: "00000000-0000-4000-8000-0000000b0001", status: "active", documentType: "invoice", establishmentCode: "001", emissionPointCode: "002", cai: "AAAA11-BBBB22" }),
      caiRange({ id: "00000000-0000-4000-8000-0000000b0002", status: "active", documentType: "receipt" }),
      caiRange({ id: "00000000-0000-4000-8000-0000000b0003", status: "pending", documentType: "invoice" }),
      caiRange({ id: "00000000-0000-4000-8000-0000000b0004", status: "suspended", documentType: "invoice" }),
    ]);

    expect(points).toEqual([{ value: "00000000-0000-4000-8000-0000000b0001", establishmentCode: "001", emissionPointCode: "002", cai: "AAAA11-BBBB22" }]);
  });

  it("gives none when there is no range", () => {
    expect(emissionPointsOf([])).toEqual([]);
  });
});
