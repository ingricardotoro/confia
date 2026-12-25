import { describe, expect, it } from "vitest";
import { decidedVoidRequestBody, invoiceVoidPage, invoiceVoidRecord, invoiceVoidRequestBody } from "../test-support/invoice-responses.ts";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { approveInvoiceVoid, getInvoiceVoidRequest, listInvoiceVoidRequests, rejectInvoiceVoid, requestInvoiceVoid } from "./invoice-void-operations.ts";

// The five operations of the void of an invoice over the real transport and the test server: the path, the query, the bearer token, the body and the
// Idempotency-Key of each write, and the schema each answer must meet.
installMswServer();

const BASE = "/api/v1/invoicing";
const ID = "7f9c24e8-3b1a-4d6e-9f2a-1c5b8a7d3e40";
const KEY = "5a1f0c1e-4f3e-4d57-9d86-0f6d6d0c1a11";
const BODY = { reason: "issued_in_error", reasonText: "La factura se emitió con el receptor equivocado" } as const;

describe("the invoice void operations", () => {
  it("lists with page, size, sort and the filters as query parameters, and the bearer token, and nothing else", async () => {
    route("get", `${BASE}/void-requests`, invoiceVoidPage([invoiceVoidRequestBody()]));

    const result = await listInvoiceVoidRequests("tok-1", { page: 1, size: 25, sort: "requestedAt,asc", status: "PENDING", invoiceId: ID });

    expect(result.kind).toBe("ok");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ page: "1", size: "25", sort: "requestedAt,asc", status: "PENDING", invoiceId: ID });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
  });

  it("does not send a filter that is absent", async () => {
    route("get", `${BASE}/void-requests`, invoiceVoidPage([]));

    await listInvoiceVoidRequests("tok", { page: 0, size: 25 });

    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ page: "0", size: "25" });
  });

  it("reads one request by its encoded id", async () => {
    route("get", `${BASE}/void-requests/${ID}`, invoiceVoidRecord(invoiceVoidRequestBody({ id: ID })));

    const result = await getInvoiceVoidRequest("tok", ID);

    expect(result.kind === "ok" && result.data.id).toBe(ID);
    expect(requests()[0]?.path).toBe(`${BASE}/void-requests/${ID}`);
  });

  it("requests the void of an invoice with the body and the Idempotency-Key, and answers the pending request", async () => {
    route("post", `${BASE}/invoices/${ID}/void-requests`, invoiceVoidRecord(invoiceVoidRequestBody(), 201));

    const result = await requestInvoiceVoid("tok", ID, BODY, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("PENDING");
    expect(requests()[0]?.method).toBe("POST");
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok");
    expect(JSON.parse(requests()[0]?.body ?? "{}")).toEqual(BODY);
  });

  it("approves with no body and the Idempotency-Key", async () => {
    route("post", `${BASE}/void-requests/${ID}/approval`, invoiceVoidRecord(decidedVoidRequestBody("APPROVED", { id: ID })));

    const result = await approveInvoiceVoid("tok", ID, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("APPROVED");
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
    expect(requests()[0]?.body).toBe("");
  });

  it("rejects with no body and the Idempotency-Key", async () => {
    route("post", `${BASE}/void-requests/${ID}/rejection`, invoiceVoidRecord(decidedVoidRequestBody("REJECTED", { id: ID })));

    const result = await rejectInvoiceVoid("tok", ID, KEY);

    expect(result.kind === "ok" && result.data.status).toBe("REJECTED");
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBe(KEY);
    expect(requests()[0]?.body).toBe("");
  });

  it("answers a problem as the failure, with its stable code", async () => {
    route("post", `${BASE}/void-requests/${ID}/approval`, problem("invoice-void-issuer-cannot-decide", 403));

    const result = await approveInvoiceVoid("tok", ID, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe("invoice-void-issuer-cannot-decide");
  });
});
