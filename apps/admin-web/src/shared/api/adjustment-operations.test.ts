import { describe, expect, it } from "vitest";
import { adjustmentPage, adjustmentRecord, adjustmentRequest, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { approveAdjustment, getAdjustment, listAdjustments, rejectAdjustment, requestAdjustment } from "./adjustment-operations.ts";

// The five operations of /api/v1/charges/adjustment-requests over the real transport and the test server: the path, the query, the bearer
// token, the body and the Idempotency-Key of each write, and the schema each answer must meet. The amounts are strings the server computed.
installMswServer();

const BASE = "/api/v1/charges/adjustment-requests";
const ID = "7f9c24e8-3b1a-4d6e-9f2a-1c5b8a7d3e40";
const KEY = "5a1f0c1e-4f3e-4d57-9d86-0f6d6d0c1a11";
const BODY = {
  chargeId: "00000000-0000-4000-8000-00000000d001",
  amount: { amount: "100.00", currency: "HNL" as const },
  reason: "Se cobró de más por un error de captura en la caja",
};

describe("the adjustment operations", () => {
  it("lists with page, size, sort and the filters as query parameters, and the bearer token, and nothing else", async () => {
    route("get", BASE, adjustmentPage([adjustmentRequest()]));

    const result = await listAdjustments("tok-1", { page: 1, size: 25, sort: "amount,desc", status: "PENDING", studentId: ID });

    expect(result.kind).toBe("ok");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ page: "1", size: "25", sort: "amount,desc", status: "PENDING", studentId: ID });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
  });

  it("does not send a filter that is absent", async () => {
    route("get", BASE, adjustmentPage([]));

    await listAdjustments("tok", { page: 0, size: 25 });

    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ page: "0", size: "25" });
  });

  it("reads a request by its id, which never changes the path, and drops the nulls the server writes", async () => {
    route("get", `${BASE}/:id`, { status: 200, contentType: "application/json", body: { ...adjustmentRequest(), decision: null, conceptName: null } });

    const result = await getAdjustment("tok", "a/b?c");

    expect(result.kind === "ok" && result.data.status).toBe("PENDING");
    expect(requests()[0]?.path).toBe(`${BASE}/a%2Fb%3Fc`);
  });

  it("requests with the Idempotency-Key and the body as the person confirmed it, and the same key again after a network failure", async () => {
    route("post", BASE, "network-error", adjustmentRecord(adjustmentRequest(), 201));

    const first = await requestAdjustment("tok-2", BODY, KEY);
    const second = await requestAdjustment("tok-2", BODY, KEY);

    expect(first.kind).toBe("network");
    expect(second.kind === "ok" && second.data.amount.amount).toBe("100.00");
    const sent = requests();
    expect(sent.map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
    expect(JSON.parse(sent[0]?.body ?? "{}")).toEqual(BODY);
  });

  it("approves with the Idempotency-Key and no body", async () => {
    route("post", `${BASE}/${ID}/approve`, adjustmentRecord(adjustmentRequest({ status: "APPROVED" })));

    const result = await approveAdjustment("tok", ID, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("APPROVED");
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
    expect(requests()[0]?.body).toBe("");
  });

  it("rejects with the reason in the body and the Idempotency-Key", async () => {
    route("post", `${BASE}/${ID}/reject`, adjustmentRecord(adjustmentRequest({ status: "REJECTED" })));

    const result = await rejectAdjustment("tok", ID, { reason: "El cobro estaba bien y no corresponde ajustarlo" }, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("REJECTED");
    expect(JSON.parse(requests()[0]?.body ?? "{}")).toEqual({ reason: "El cobro estaba bien y no corresponde ajustarlo" });
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
  });

  it.each([
    ["approval-expired", 409],
    ["adjustment-already-decided", 409],
    ["adjustment-exceeds-balance", 409],
    ["charge-not-adjustable", 409],
    ["posting-accounts-incomplete", 409],
    ["self-approval-forbidden", 403],
    ["idempotency-payload-mismatch", 422],
  ] as const)("gives the %s answer as a problem with its code", async (code, status) => {
    route("post", `${BASE}/${ID}/approve`, problem(code, status));

    const result = await approveAdjustment("tok", ID, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe(code);
  });
});
