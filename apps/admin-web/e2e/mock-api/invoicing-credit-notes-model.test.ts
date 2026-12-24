import { describe, expect, it } from "vitest";
import { createInvoicingModel, DEFAULT_INVOICING, INVOICING_BASE, type InvoicingModel } from "./invoicing-model.ts";
import { invoiceId } from "./invoicing-seed.ts";

// The simulated credit notes (invoicing-credit-notes cut): the refusals the real server gives, in its order (the same issuer, the reason, each line against what is left of
// it, the range), the Idempotency-Key kept per request, the invoice that becomes credited and shows what is left of each line, and the read of a note. Fictitious data only.
// The real rules are the backend's.
const NOW = () => new Date("2026-12-22T18:00:00Z");
const INVOICE = invoiceId(1);
const NOTES = `${INVOICING_BASE}/invoices/${INVOICE}/credit-notes`;
const line = (lineNumber: number, amount: string) => ({ lineNumber, amount: { amount, currency: "HNL" } });
const request = (lines = [line(1, "100.00")], reason = "amount_error", reasonText: string | null = null) => ({ lines, reason, reasonText });

const build = (options: Partial<typeof DEFAULT_INVOICING> = {}): InvoicingModel => createInvoicingModel({ ...DEFAULT_INVOICING, invoices: "issued-by-other", ...options }, NOW);
const send = (target: InvoicingModel, method: string, path: string, body?: unknown, key: string | null = "key-1") =>
  target.handle({ method, path, query: new URLSearchParams(), body, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => ((response?.body as { type?: string } | undefined)?.type ?? "").split("/").pop() ?? "";
const bodyOf = (response: { body?: unknown } | undefined) => response?.body as Record<string, unknown>;
const amount = (value: unknown): string => (value as { amount: string }).amount;

describe("the issuance of a credit note", () => {
  it("numbers the note, answers its lines and totals, and leaves the invoice credited with what is left of each line", () => {
    const model = build();

    const response = send(model, "POST", NOTES, request([line(1, "100.00"), line(2, "225")]));

    expect(response?.status).toBe(201);
    const note = bodyOf(response);
    expect(note["number"]).toBe("001-002-03-00000001");
    expect(note["originalInvoiceId"]).toBe(INVOICE);
    expect(amount(note["grandTotal"])).toBe("325.00");
    const invoice = bodyOf(send(model, "GET", `${INVOICING_BASE}/invoices/${INVOICE}`));
    expect(invoice["status"]).toBe("credited");
    const lines = invoice["lines"] as { uncreditedTotal: { amount: string } }[];
    expect(lines.map((each) => each.uncreditedTotal.amount)).toEqual(["475.00", "0.00"]);
    expect((invoice["creditNotes"] as unknown[]).length).toBe(1);
    expect(bodyOf(send(model, "GET", `${INVOICING_BASE}/credit-notes/${String(note["id"])}`))["number"]).toBe("001-002-03-00000001");
  });

  it("refuses an amount above what is left of the line, counting the earlier notes", () => {
    const model = build();
    send(model, "POST", NOTES, request([line(2, "200.00")]), "key-1");

    expect(code(send(model, "POST", NOTES, request([line(2, "25.01")]), "key-2"))).toBe("credit-note-exceeds-uncredited");
    expect(send(model, "POST", NOTES, request([line(2, "25.00")]), "key-3")?.status).toBe(201);
  });

  it("refuses the account that issued the invoice, before anything else", () => {
    expect(code(send(build({ invoices: "issued" }), "POST", NOTES, request()))).toBe("credit-note-same-actor");
  });

  it("refuses the reason Otro without its words, a line the invoice does not have, and the missing range", () => {
    const model = build();
    expect(code(send(model, "POST", NOTES, request([line(1, "1.00")], "other")))).toBe("credit-note-reason-required");
    expect(code(send(model, "POST", NOTES, request([line(9, "1.00")])))).toBe("invalid-fiscal-document");
    expect(code(send(build({ creditNotes: "no-range" }), "POST", NOTES, request()))).toBe("no-active-cai-range");
  });

  it("needs the Idempotency-Key, answers the same note to the same key and request, and refuses the same key with another request", () => {
    const model = build();
    expect(code(send(model, "POST", NOTES, request(), null))).toBe("idempotency-key-missing");
    const first = send(model, "POST", NOTES, request(), "same");
    const again = send(model, "POST", NOTES, request(), "same");

    expect(bodyOf(again)["id"]).toBe(bodyOf(first)["id"]);
    expect(model.creditNotes()).toHaveLength(1);
    expect(code(send(model, "POST", NOTES, request([line(1, "5.00")]), "same"))).toBe("idempotency-payload-mismatch");
  });

  it("answers 404 for an invoice or a note that does not exist and refuses every write when the scenario forbids them", () => {
    const model = build();
    expect(send(model, "POST", `${INVOICING_BASE}/invoices/${invoiceId(99)}/credit-notes`, request())?.status).toBe(404);
    expect(send(model, "GET", `${INVOICING_BASE}/credit-notes/${invoiceId(99)}`)?.status).toBe(404);
    expect(send(build({ writes: "forbidden" }), "POST", NOTES, request())?.status).toBe(403);
  });
});
