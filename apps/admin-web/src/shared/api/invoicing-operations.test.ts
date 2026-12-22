import { describe, expect, it } from "vitest";
import { CAI_REGISTRANT, caiRange, caiRangePage, caiRangeRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { invoiceBody, invoicePage, invoiceRecord, invoiceSummary } from "../test-support/invoice-responses.ts";
import { activateCaiRange, getCaiRange, getInvoice, issueInvoice, listCaiRanges, listInvoices, registerCaiRange, suspendCaiRange } from "./invoicing-operations.ts";

// The five operations of /api/v1/invoicing/cai-ranges over the real transport and the test server: the path, the query, the
// bearer token and the body of each, and the schema each answer must meet. None moves money (a CAI range is configuration), so
// none sends an Idempotency-Key.
installMswServer();

const BASE = "/api/v1/invoicing/cai-ranges";
const ID = "7f9c24e8-3b1a-4d6e-9f2a-1c5b8a7d3e40";
const NEW_RANGE = {
  cai: "A1B2C3-D4E5F6",
  documentType: "invoice",
  establishmentCode: "001",
  emissionPointCode: "001",
  rangeFrom: 1,
  rangeTo: 1000,
  authorizedOn: "2026-11-01",
  issuanceDeadline: "2027-07-01",
} as const;

describe("the listing", () => {
  it("sends page, size, sort and the status as query parameters, and the bearer token, and nothing else", async () => {
    route("get", BASE, caiRangePage([caiRange()]));

    const result = await listCaiRanges("tok-1", { page: 1, size: 50, sort: "authorizedOn,desc", status: "active" });

    expect(result.kind).toBe("ok");
    const [sent] = requests();
    expect(sent?.method).toBe("GET");
    expect(sent?.path).toBe(BASE);
    expect(Object.fromEntries(new URLSearchParams(sent?.search))).toEqual({ page: "1", size: "50", sort: "authorizedOn,desc", status: "active" });
    expect(sent?.headers.get("Authorization")).toBe("Bearer tok-1");
    expect(sent?.headers.has("Idempotency-Key")).toBe(false);
  });

  it("leaves out a filter that is not set", async () => {
    route("get", BASE, caiRangePage([]));

    await listCaiRanges("tok", { page: 0, size: 25, status: undefined });

    expect(requests()[0]?.search).toBe("?page=0&size=25");
  });

  it("answers a page that breaks the contract as an unexpected response", async () => {
    route("get", BASE, { status: 200, body: { items: [{ id: "x" }], page: 0, size: 25, total: 1 }, contentType: "application/json" });

    expect((await listCaiRanges("tok", { page: 0, size: 25 })).kind).toBe("unexpected-response");
  });

  it("answers a refusal as the problem the server sent", async () => {
    route("get", BASE, problem("forbidden", 403));

    const result = await listCaiRanges("tok", { page: 0, size: 25 });

    expect(result.kind === "problem" && result.problem.code).toBe("forbidden");
  });
});

describe("one range", () => {
  it("reads it by its encoded id", async () => {
    route("get", `${BASE}/${ID}`, caiRangeRecord(caiRange({ id: ID })));

    const result = await getCaiRange("tok", ID);

    expect(result.kind === "ok" && result.data.id).toBe(ID);
    expect(requests()[0]?.path).toBe(`${BASE}/${ID}`);
  });
});

describe("the writes", () => {
  it("registers a range with the body as given, without an Idempotency-Key, and reads the 201", async () => {
    route("post", BASE, caiRangeRecord(caiRange({ ...NEW_RANGE, registeredBy: CAI_REGISTRANT }), 201));

    const result = await registerCaiRange("tok-2", NEW_RANGE);

    expect(result.kind).toBe("ok");
    const [sent] = requests();
    expect(sent?.method).toBe("POST");
    expect(sent?.path).toBe(BASE);
    expect(JSON.parse(sent?.body ?? "{}")).toEqual(NEW_RANGE);
    expect(sent?.headers.get("Authorization")).toBe("Bearer tok-2");
    expect(sent?.headers.has("Idempotency-Key")).toBe(false);
  });

  it("activates with no body", async () => {
    route("post", `${BASE}/${ID}/activation`, caiRangeRecord(caiRange({ id: ID, status: "active" })));

    const result = await activateCaiRange("tok", ID);

    expect(result.kind === "ok" && result.data.status).toBe("active");
    expect(requests()[0]?.method).toBe("POST");
    expect(requests()[0]?.body).toBe("");
    expect(requests()[0]?.headers.has("Idempotency-Key")).toBe(false);
  });

  it("suspends with the reason as the only member of the body", async () => {
    route("post", `${BASE}/${ID}/suspension`, caiRangeRecord(caiRange({ id: ID, status: "suspended", suspensionReason: "Error de captura" })));

    const result = await suspendCaiRange("tok", ID, { reason: "Error de captura" });

    expect(result.kind === "ok" && result.data.status).toBe("suspended");
    expect(JSON.parse(requests()[0]?.body ?? "{}")).toEqual({ reason: "Error de captura" });
  });

  it("answers a 409 with the problem code, so the screen can say what happened", async () => {
    route("post", `${BASE}/${ID}/activation`, problem("cai-range-active-exists", 409));

    const result = await activateCaiRange("tok", ID);

    expect(result.kind === "problem" && result.problem.code).toBe("cai-range-active-exists");
  });
});

// The three operations of /api/v1/invoicing/invoices (invoicing-invoice-issuance cut). Issuing takes a correlative that is never given back, so it
// is the one operation of the invoicing that sends the Idempotency-Key of the person's intent; the two reads send none.
const INVOICES = "/api/v1/invoicing/invoices";
const INVOICE_ID = "00000000-0000-4000-8000-0000000e0001";
const PAYMENT_ID = "00000000-0000-4000-8000-0000000d0001";
const KEY = "key-0001-issue";
const ISSUE = { paymentId: PAYMENT_ID, establishmentCode: "001", emissionPointCode: "002" } as const;

describe("the invoices", () => {
  it("lists the invoice of a payment with the paging and the payment as the only query, and the bearer token", async () => {
    route("get", INVOICES, invoicePage([invoiceSummary({ paymentId: PAYMENT_ID })]));

    const result = await listInvoices("tok-3", { page: 0, size: 1, paymentId: PAYMENT_ID });

    expect(result.kind === "ok" && result.data.items).toHaveLength(1);
    const [sent] = requests();
    expect(sent?.method).toBe("GET");
    expect(sent?.path).toBe(INVOICES);
    expect(Object.fromEntries(new URLSearchParams(sent?.search))).toEqual({ page: "0", size: "1", paymentId: PAYMENT_ID });
    expect(sent?.headers.get("Authorization")).toBe("Bearer tok-3");
    expect(sent?.headers.has("Idempotency-Key")).toBe(false);
  });

  it("reads one invoice by its encoded id, with its lines and totals as the server sent them", async () => {
    route("get", `${INVOICES}/${INVOICE_ID}`, invoiceRecord(invoiceBody({ id: INVOICE_ID })));

    const result = await getInvoice("tok", INVOICE_ID);

    expect(result.kind === "ok" && result.data.grandTotal).toEqual({ amount: "1150.00", currency: "HNL" });
    expect(requests()[0]?.path).toBe(`${INVOICES}/${INVOICE_ID}`);
    expect(requests()[0]?.headers.has("Idempotency-Key")).toBe(false);
  });

  it("answers an invoice that breaks the contract as an unexpected response", async () => {
    route("get", `${INVOICES}/${INVOICE_ID}`, { status: 200, body: { id: INVOICE_ID }, contentType: "application/json" });

    expect((await getInvoice("tok", INVOICE_ID)).kind).toBe("unexpected-response");
  });

  it("issues with the body as given and the Idempotency-Key of the intent, and reads the 201", async () => {
    route("post", INVOICES, invoiceRecord(invoiceBody({ id: INVOICE_ID, paymentId: PAYMENT_ID }), 201));

    const result = await issueInvoice("tok-4", ISSUE, KEY);

    expect(result.kind === "ok" && result.data.number).toBe("001-002-01-00000001");
    const [sent] = requests();
    expect(sent?.method).toBe("POST");
    expect(sent?.path).toBe(INVOICES);
    expect(JSON.parse(sent?.body ?? "{}")).toEqual(ISSUE);
    expect(sent?.headers.get("Idempotency-Key")).toBe(KEY);
    expect(sent?.headers.get("Authorization")).toBe("Bearer tok-4");
  });

  it.each([
    ["payment-not-invoiceable", 409],
    ["payment-already-invoiced", 409],
    ["no-active-cai-range", 409],
    ["cai-range-exhausted", 409],
    ["cai-range-deadline-passed", 409],
    ["invoice-receiver-missing", 422],
    ["payment-nothing-to-invoice", 422],
    ["idempotency-payload-mismatch", 422],
  ] as const)("answers %s as the problem code the server sent", async (code, status) => {
    route("post", INVOICES, problem(code, status));

    const result = await issueInvoice("tok", ISSUE, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe(code);
  });
});
