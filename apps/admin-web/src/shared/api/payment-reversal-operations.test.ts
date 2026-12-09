import { describe, expect, it } from "vitest";
import { paymentReversal, paymentReversalPage, paymentReversalRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import {
  approvePaymentReversal,
  getPaymentReversal,
  listPaymentReversals,
  rejectPaymentReversal,
  requestPaymentReversal,
} from "./payment-reversal-operations.ts";

// The five operations of the reversal of a payment over the real transport and the test server: the path, the query, the bearer token, the body and
// the Idempotency-Key of each write, and the schema each answer must meet. The amounts are strings the server rounded.
installMswServer();

const BASE = "/api/v1/payments/reversal-requests";
const ID = "7f9c24e8-3b1a-4d6e-9f2a-1c5b8a7d3e40";
const PAYMENT = "00000000-0000-4000-8000-000000600003";
const KEY = "5a1f0c1e-4f3e-4d57-9d86-0f6d6d0c1a11";
const BODY = { reason: "Cobro duplicado por un error de captura en la caja" };

describe("the payment reversal operations", () => {
  it("lists with page, size, sort and the filters as query parameters, and the bearer token, and nothing else", async () => {
    route("get", BASE, paymentReversalPage([paymentReversal()]));

    const result = await listPaymentReversals("tok-1", { page: 1, size: 25, sort: "amount,desc", status: "PENDING", studentId: ID });

    expect(result.kind).toBe("ok");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ page: "1", size: "25", sort: "amount,desc", status: "PENDING", studentId: ID });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
  });

  it("does not send a filter that is absent", async () => {
    route("get", BASE, paymentReversalPage([]));

    await listPaymentReversals("tok", { page: 0, size: 25 });

    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ page: "0", size: "25" });
  });

  it("reads a request by its id, which never changes the path, and drops the nulls the server writes", async () => {
    route("get", `${BASE}/:id`, { status: 200, contentType: "application/json", body: { ...paymentReversal(), decision: null, studentCode: null } });

    const result = await getPaymentReversal("tok", "a/b?c");

    expect(result.kind === "ok" && result.data.status).toBe("PENDING");
    expect(requests()[0]?.path).toBe(`${BASE}/a%2Fb%3Fc`);
  });

  it("requests the reversal of a payment with the Idempotency-Key and the reason as the person wrote it, and the same key again after a network failure", async () => {
    route("post", `/api/v1/payments/${PAYMENT}/reversal-requests`, "network-error", paymentReversalRecord(paymentReversal(), 201));

    const first = await requestPaymentReversal("tok-2", PAYMENT, BODY, KEY);
    const second = await requestPaymentReversal("tok-2", PAYMENT, BODY, KEY);

    expect(first.kind).toBe("network");
    expect(second.kind === "ok" && second.data.amount.amount).toBe("1500.00");
    const sent = requests();
    expect(sent.map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
    expect(JSON.parse(sent[0]?.body ?? "{}")).toEqual(BODY);
  });

  it("encodes the id of the payment in the path of the request", async () => {
    route("post", "/api/v1/payments/:id/reversal-requests", paymentReversalRecord(paymentReversal(), 201));

    await requestPaymentReversal("tok", "a/b", BODY, KEY);

    expect(requests()[0]?.path).toBe("/api/v1/payments/a%2Fb/reversal-requests");
  });

  it("approves with the Idempotency-Key and no body", async () => {
    route("post", `${BASE}/${ID}/approve`, paymentReversalRecord(paymentReversal({ status: "APPROVED" })));

    const result = await approvePaymentReversal("tok", ID, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("APPROVED");
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
    expect(requests()[0]?.body).toBe("");
  });

  it("rejects with the reason in the body and the Idempotency-Key", async () => {
    route("post", `${BASE}/${ID}/reject`, paymentReversalRecord(paymentReversal({ status: "REJECTED" })));

    const result = await rejectPaymentReversal("tok", ID, { reason: "El cobro estaba bien y no corresponde reversarlo" }, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("REJECTED");
    expect(JSON.parse(requests()[0]?.body ?? "{}")).toEqual({ reason: "El cobro estaba bien y no corresponde reversarlo" });
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
  });

  it.each([
    ["payment-not-reversible", 409],
    ["payment-reversal-pending", 409],
    ["payment-reversal-already-decided", 409],
    ["cash-session-not-open", 409],
    ["self-approval-forbidden", 403],
  ] as const)("keeps the %s problem of the server as a problem the screens can sort", async (code, status) => {
    route("post", `${BASE}/${ID}/approve`, problem(code, status));

    const result = await approvePaymentReversal("tok", ID, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe(code);
  });

  it("refuses an answer that does not meet the contract", async () => {
    route("get", `${BASE}/${ID}`, { status: 200, contentType: "application/json", body: { ...paymentReversal(), status: "SOMETHING" } });

    const result = await getPaymentReversal("tok", ID);

    expect(result.kind).toBe("unexpected-response");
  });
});
