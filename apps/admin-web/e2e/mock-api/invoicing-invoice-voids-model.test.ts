import { describe, expect, it } from "vitest";
import { createInvoicingModel, DEFAULT_INVOICING, INVOICING_BASE, type InvoicingModel } from "./invoicing-model.ts";
import { invoiceId } from "./invoicing-seed.ts";

// The simulated void of an invoice (invoicing-invoice-voids cut): the refusals the real server gives, in its order (the key, the request, the invoice, its state, the day, the request
// waiting; and for a decision: decided, expired, the issuer, the requester, the invoice), the Idempotency-Key kept per request, the invoice that becomes voided and frees its payment, the
// request that the invoice shows, and the inbox with its filter and its order. Fictitious data only. The real rules are the backend's.
let clock = new Date("2026-12-22T18:00:00Z");
const NOW = () => clock;
const INVOICE = invoiceId(1);
const REQUEST = `${INVOICING_BASE}/invoices/${INVOICE}/void-requests`;
const LIST = `${INVOICING_BASE}/void-requests`;
const TEXT = "La factura se emitió con el receptor equivocado";
const body = (reason = "issued_in_error", reasonText = TEXT) => ({ reason, reasonText });

const build = (options: Partial<typeof DEFAULT_INVOICING> = {}): InvoicingModel => {
  clock = new Date("2026-12-22T18:00:00Z");
  return createInvoicingModel({ ...DEFAULT_INVOICING, invoices: "issued-by-other", ...options }, NOW);
};
const send = (target: InvoicingModel, method: string, path: string, payload?: unknown, key: string | null = "key-1", query = new URLSearchParams()) =>
  target.handle({ method, path, query, body: payload, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => ((response?.body as { type?: string } | undefined)?.type ?? "").split("/").pop() ?? "";
const bodyOf = (response: { body?: unknown } | undefined) => response?.body as Record<string, unknown>;
const pendingId = (target: InvoicingModel): string => target.voidRequests()[0]?.id ?? "";

describe("the request to void an invoice", () => {
  it("answers the pending request with its deadline 72 hours later, and the invoice then shows it", () => {
    const model = build();

    const response = send(model, "POST", REQUEST, body());

    expect(response?.status).toBe(201);
    const request = bodyOf(response);
    expect(request["status"]).toBe("PENDING");
    expect(request["invoiceNumber"]).toBe("001-002-01-00000700");
    expect(request["expiresAt"]).toBe("2026-12-25T18:00:00.000Z");
    const invoice = bodyOf(send(model, "GET", `${INVOICING_BASE}/invoices/${INVOICE}`));
    expect(invoice["status"]).toBe("issued");
    expect((invoice["voidRequest"] as { id: string }).id).toBe(request["id"]);
  });

  it("needs the Idempotency-Key, answers the same request to the same key and body, and refuses the same key with another body", () => {
    const model = build();
    expect(code(send(model, "POST", REQUEST, body(), null))).toBe("idempotency-key-missing");

    const first = send(model, "POST", REQUEST, body(), "key-1");
    const again = send(model, "POST", REQUEST, body(), "key-1");

    expect(bodyOf(again)["id"]).toBe(bodyOf(first)["id"]);
    expect(model.voidRequests()).toHaveLength(1);
    expect(code(send(model, "POST", REQUEST, body("other"), "key-1"))).toBe("idempotency-payload-mismatch");
  });

  it("refuses a text under 20 characters as a field error, a second pending request, an invoice with credit notes and a window that closed", () => {
    // The bounds of the text are the generated request: the server answers its field errors as a 400.
    expect(code(send(build(), "POST", REQUEST, body("other", "x".repeat(19))))).toBe("validation-failed");
    const pending = build();
    send(pending, "POST", REQUEST, body(), "key-1");
    expect(code(send(pending, "POST", REQUEST, body(), "key-2"))).toBe("invoice-void-request-pending");
    const credited = build();
    send(credited, "POST", `${INVOICING_BASE}/invoices/${INVOICE}/credit-notes`, { lines: [{ lineNumber: 1, amount: { amount: "10.00", currency: "HNL" } }], reason: "amount_error", reasonText: null }, "note-1");
    expect(code(send(credited, "POST", REQUEST, body()))).toBe("invoice-has-credit-notes");
    expect(code(send(build({ voids: "window-closed" }), "POST", REQUEST, body()))).toBe("invoice-void-window-closed");
  });

  it("refuses a body that breaks the contract and an invoice that does not exist", () => {
    expect(code(send(build(), "POST", REQUEST, { reason: "invented", reasonText: TEXT }))).toBe("validation-failed");
    expect(code(send(build(), "POST", `${INVOICING_BASE}/invoices/${invoiceId(9)}/void-requests`, body()))).toBe("resource-not-found");
  });
});

describe("the decision of a request to void", () => {
  const decide = (model: InvoicingModel, kind: "approval" | "rejection", key = "key-d") => send(model, "POST", `${LIST}/${pendingId(model)}/${kind}`, undefined, key);

  it("approves a request of another account: the request is approved and the invoice voided, which frees its payment", () => {
    const model = build({ voidRequests: "pending-by-other" });
    expect(model.hasInvoice(model.invoices()[0]?.paymentId ?? "")).toBe(true);

    const response = decide(model, "approval");

    expect(response?.status).toBe(200);
    expect(bodyOf(response)["status"]).toBe("APPROVED");
    const invoice = bodyOf(send(model, "GET", `${INVOICING_BASE}/invoices/${INVOICE}`));
    expect(invoice["status"]).toBe("voided");
    expect((invoice["voidRequest"] as { status: string }).status).toBe("APPROVED");
    expect(model.hasInvoice(model.invoices()[0]?.paymentId ?? "")).toBe(false);
  });

  it("rejects a request: the invoice stays issued and no request waits, so another can be asked", () => {
    const model = build({ voidRequests: "pending-by-other" });

    expect(bodyOf(decide(model, "rejection"))["status"]).toBe("REJECTED");

    expect(bodyOf(send(model, "GET", `${INVOICING_BASE}/invoices/${INVOICE}`))["status"]).toBe("issued");
    expect(send(model, "POST", REQUEST, body(), "key-2")?.status).toBe(201);
  });

  it("refuses the account that asked, and the one that issued the invoice, as the server does", () => {
    const own = build();
    send(own, "POST", REQUEST, body());
    expect(code(decide(own, "approval"))).toBe("invoice-void-requester-cannot-decide");
    expect(code(decide(build({ invoices: "issued", voidRequests: "pending-by-other" }), "approval"))).toBe("invoice-void-issuer-cannot-decide");
  });

  it("refuses a request already decided, one that expired, and an approval when the window closed", () => {
    const decided = build({ voidRequests: "pending-by-other" });
    decide(decided, "rejection", "key-1");
    expect(code(decide(decided, "approval", "key-2"))).toBe("invoice-void-request-already-decided");
    const expired = build({ voidRequests: "pending-by-other" });
    clock = new Date("2026-12-26T18:00:00Z");
    expect(code(decide(expired, "approval"))).toBe("invoice-void-request-expired");
    expect(code(decide(build({ voidRequests: "pending-by-other", voids: "window-closed" }), "approval"))).toBe("invoice-void-window-closed");
  });

  it("answers the same decision to the same key, and refuses an unknown request and a voided invoice that is asked again", () => {
    const model = build({ voidRequests: "pending-by-other" });
    const first = decide(model, "approval", "key-1");
    expect(bodyOf(decide(model, "approval", "key-1"))["id"]).toBe(bodyOf(first)["id"]);
    expect(code(send(model, "POST", `${LIST}/00000000-0000-4000-8000-0000000a0999/approval`, undefined, "key-2"))).toBe("resource-not-found");
    expect(code(send(model, "POST", REQUEST, body(), "key-3"))).toBe("fiscal-document-already-voided");
  });

  it("refuses every write when the scenario forbids them", () => {
    const model = build({ voidRequests: "pending-by-other", writes: "forbidden" });

    expect(code(send(model, "POST", REQUEST, body()))).toBe("forbidden");
    expect(code(decide(model, "approval"))).toBe("forbidden");
  });
});

describe("the inbox of void requests", () => {
  const query = (entries: Record<string, string>) => new URLSearchParams(entries);

  it("lists the requests newest first with their derived status, filters by status and reads one", () => {
    const model = build({ voidRequests: "pending-by-other" });
    expect(bodyOf(send(model, "GET", LIST, undefined, null, query({ page: "0", size: "25" })))["total"]).toBe(1);

    const none = bodyOf(send(model, "GET", LIST, undefined, null, query({ page: "0", size: "25", status: "APPROVED" })));
    expect(none["total"]).toBe(0);
    clock = new Date("2026-12-26T18:00:00Z");
    const expired = bodyOf(send(model, "GET", LIST, undefined, null, query({ status: "EXPIRED" })));
    expect(expired["total"]).toBe(1);
    expect(bodyOf(send(model, "GET", `${LIST}/${pendingId(model)}`, undefined, null))["status"]).toBe("EXPIRED");
  });

  it("refuses a status or an order the server does not take, and answers 404 for a request that does not exist", () => {
    const model = build({ voidRequests: "pending-by-other" });

    expect(code(send(model, "GET", LIST, undefined, null, query({ status: "pending" })))).toBe("validation-failed");
    expect(code(send(model, "GET", LIST, undefined, null, query({ sort: "reason,asc" })))).toBe("validation-failed");
    expect(code(send(model, "GET", `${LIST}/00000000-0000-4000-8000-0000000a0999`, undefined, null))).toBe("resource-not-found");
  });

  it("starts with no request", () => {
    const model = build();
    expect(bodyOf(send(model, "GET", LIST, undefined, null, query({})))["total"]).toBe(0);
  });
});
