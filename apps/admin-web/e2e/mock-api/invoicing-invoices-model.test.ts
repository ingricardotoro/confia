import { describe, expect, it } from "vitest";
import { createCashboxModel, DEFAULT_CASHBOX } from "./cashbox-model.ts";
import { createChargeVoidModel, DEFAULT_CHARGE_VOID } from "./charge-void-model.ts";
import { createInvoicingModel, DEFAULT_INVOICING, INVOICING_BASE, type InvoicingModel } from "./invoicing-model.ts";
import { CAI_IDS, INVOICED_PAYMENT, invoiceId } from "./invoicing-seed.ts";
import { createPaymentsModel, DEFAULT_PAYMENTS, paymentId, type PaymentsModel } from "./payments-model.ts";
import { createStatementModel, DEFAULT_STATEMENT } from "./statement-model.ts";
import { createStudentsModel } from "./students-model.ts";

// The simulated invoices (invoicing-invoice-issuance cut): the issuance of the invoice of a confirmed payment, with the refusals the real server gives in its order (a payment that
// does not exist, one that is not confirmed, one that already has an invoice, no active range of invoices for the emission point, a range with no number left, a payment applied
// to no charge), the Idempotency-Key kept per request, the number taken from the active range, the reads, and the refusal to reverse an invoiced payment. Fictitious data only.
// The real rules are the backend's.
const NOW = () => new Date("2026-12-22T18:00:00Z");
const INVOICES = `${INVOICING_BASE}/invoices`;
const PAYMENT = paymentId(4);
const TRANSFER = paymentId(1);
const NO_CHARGES = paymentId(3);
const ISSUE = { paymentId: PAYMENT, establishmentCode: "001", emissionPointCode: "002" };

interface Built {
  readonly invoicing: InvoicingModel;
  readonly payments: PaymentsModel;
}

function build(invoicing: Partial<typeof DEFAULT_INVOICING> = {}, seed: "invoiceable" | "mixed" = "invoiceable"): Built {
  const students = createStudentsModel();
  const charges = createChargeVoidModel(DEFAULT_CHARGE_VOID, { students }, NOW);
  const statement = createStatementModel(DEFAULT_STATEMENT, { students }, NOW);
  const cashbox = createCashboxModel({ ...DEFAULT_CASHBOX, seed: "mine-open" }, NOW);
  const ref: { current?: InvoicingModel } = {};
  const payments = createPaymentsModel(
    { ...DEFAULT_PAYMENTS, seed },
    { students, charges, statement, cashbox, invoiced: (id) => ref.current?.hasInvoice(id) === true },
    NOW,
  );
  const model = createInvoicingModel({ ...DEFAULT_INVOICING, ...invoicing }, NOW, { payments });
  ref.current = model;
  return { invoicing: model, payments };
}

const send = (target: InvoicingModel, method: string, path: string, body?: unknown, key: string | null = "key-1", query = "") =>
  target.handle({ method, path, query: new URLSearchParams(query), body, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => ((response?.body as { type?: string } | undefined)?.type ?? "").split("/").pop() ?? "";
const bodyOf = (response: { body?: unknown } | undefined) => response?.body as Record<string, unknown>;
const amount = (value: unknown): string => (value as { amount: string }).amount;

describe("the issuance of an invoice", () => {
  it("takes the next number of the active range of invoices and answers the invoice with its lines, issuer and totals, without any RTN", () => {
    const { invoicing } = build();

    const response = send(invoicing, "POST", INVOICES, ISSUE);

    expect(response?.status).toBe(201);
    const invoice = bodyOf(response);
    // The active range of the seed has assigned up to 700.
    expect(invoice["number"]).toBe("001-002-01-00000701");
    expect(invoice["sequenceNumber"]).toBe(701);
    expect(invoice["status"]).toBe("issued");
    expect(invoice["paymentId"]).toBe(PAYMENT);
    expect(invoice["receiverHasRtn"]).toBe(false);
    expect(JSON.stringify(invoice)).not.toMatch(/"rtn":"\d{13,14}","receiver/);
    expect((invoice["lines"] as unknown[]).length).toBe(2);
    expect(amount(invoice["grandTotal"])).toBe("1500.00");
    expect(amount(invoice["subtotal"])).toBe("1500.00");
    expect(amount(invoice["taxTotal"])).toBe("0.00");
    expect(String(invoice["contentHash"])).toMatch(/^[0-9a-f]{64}$/);
  });

  it("moves the range: the consumption of the CAI screens follows the number taken", () => {
    const { invoicing } = build();

    send(invoicing, "POST", INVOICES, ISSUE);

    expect(invoicing.ranges().find((row) => row.id === CAI_IDS.active)?.currentNumber).toBe(701);
  });

  it("answers the same invoice to the same key and the same request, and takes no second number", () => {
    const { invoicing } = build();

    const first = send(invoicing, "POST", INVOICES, ISSUE, "key-a");
    const again = send(invoicing, "POST", INVOICES, ISSUE, "key-a");

    expect(bodyOf(again)["id"]).toBe(bodyOf(first)["id"]);
    expect(invoicing.invoices()).toHaveLength(1);
    expect(invoicing.ranges().find((row) => row.id === CAI_IDS.active)?.currentNumber).toBe(701);
  });

  it("refuses the same key with another request with 422 and changes nothing", () => {
    const { invoicing } = build();
    send(invoicing, "POST", INVOICES, ISSUE, "key-a");

    const other = send(invoicing, "POST", INVOICES, { ...ISSUE, emissionPointCode: "003" }, "key-a");

    expect(other?.status).toBe(422);
    expect(code(other)).toBe("idempotency-payload-mismatch");
    expect(invoicing.invoices()).toHaveLength(1);
  });

  it("refuses a payment that already has an invoice under another key with 409 and takes no number", () => {
    const { invoicing } = build();
    send(invoicing, "POST", INVOICES, ISSUE, "key-a");

    const second = send(invoicing, "POST", INVOICES, ISSUE, "key-b");

    expect(second?.status).toBe(409);
    expect(code(second)).toBe("payment-already-invoiced");
    expect(invoicing.ranges().find((row) => row.id === CAI_IDS.active)?.currentNumber).toBe(701);
  });

  it("refuses with no key, a payment that does not exist, one that is not confirmed and one applied to no charge, in the codes of the server", () => {
    const { invoicing } = build({}, "mixed");

    expect(code(send(invoicing, "POST", INVOICES, ISSUE, null))).toBe("idempotency-key-missing");
    expect(code(send(invoicing, "POST", INVOICES, { ...ISSUE, paymentId: "00000000-0000-4000-8000-0000000ffff1" }, "k1"))).toBe("resource-not-found");
    const declared = send(invoicing, "POST", INVOICES, { ...ISSUE, paymentId: TRANSFER }, "k2");
    expect(declared?.status).toBe(409);
    expect(code(declared)).toBe("payment-not-invoiceable");
    const nothing = send(invoicing, "POST", INVOICES, { ...ISSUE, paymentId: NO_CHARGES }, "k3");
    expect(nothing?.status).toBe(422);
    expect(code(nothing)).toBe("payment-nothing-to-invoice");
    expect(invoicing.invoices()).toHaveLength(0);
  });

  it("refuses with no active range of invoices for the emission point with 409, and takes no number", () => {
    const { invoicing } = build();

    const response = send(invoicing, "POST", INVOICES, { ...ISSUE, emissionPointCode: "009" });

    expect(response?.status).toBe(409);
    expect(code(response)).toBe("no-active-cai-range");
  });

  it("refuses with no range at all, and when the range has no number left", () => {
    expect(code(send(build({ seed: "empty" }).invoicing, "POST", INVOICES, ISSUE))).toBe("no-active-cai-range");
    const exhausted = send(build({ issuance: "exhausted" }).invoicing, "POST", INVOICES, ISSUE);
    expect(exhausted?.status).toBe(409);
    expect(code(exhausted)).toBe("cai-range-exhausted");
  });

  it("refuses every write with 403 when the person cannot write", () => {
    const { invoicing } = build({ writes: "forbidden" });

    expect(send(invoicing, "POST", INVOICES, ISSUE)?.status).toBe(403);
  });

  it("refuses a body that breaks the contract with 400", () => {
    const { invoicing } = build();

    expect(send(invoicing, "POST", INVOICES, { paymentId: "x" })?.status).toBe(400);
  });
});

describe("the reads of the invoices", () => {
  it("lists the invoice of a payment, paged by the server, and nothing for a payment with none", () => {
    const { invoicing } = build({ invoices: "issued" }, "mixed");

    const found = send(invoicing, "GET", INVOICES, undefined, null, `paymentId=${INVOICED_PAYMENT}&page=0&size=1`);
    const none = send(invoicing, "GET", INVOICES, undefined, null, `paymentId=${PAYMENT}&page=0&size=1`);

    expect(bodyOf(found)).toMatchObject({ page: 0, size: 1, total: 1 });
    expect((bodyOf(found)["items"] as { number: string }[])[0]?.number).toBe("001-002-01-00000700");
    expect(bodyOf(none)).toMatchObject({ items: [], total: 0 });
  });

  it("reads the seeded invoice with a taxed line and an exempt one, and the totals the sums of the lines in cents", () => {
    const { invoicing } = build({ invoices: "issued" }, "mixed");

    const response = send(invoicing, "GET", `${INVOICES}/${invoiceId(1)}`, undefined, null);

    const invoice = bodyOf(response);
    expect(invoice["receiverHasRtn"]).toBe(true);
    expect((invoice["lines"] as { taxRatePercent: string | null }[]).map((line) => line.taxRatePercent)).toEqual(["15.0000", null]);
    expect(amount(invoice["subtotal"])).toBe("725.00");
    expect(amount(invoice["taxTotal"])).toBe("75.00");
    expect(amount(invoice["grandTotal"])).toBe("800.00");
  });

  it("answers 404 for an invoice that does not exist, 400 for an id that is not one, and fails first when asked to", () => {
    const { invoicing } = build();

    expect(send(invoicing, "GET", `${INVOICES}/${invoiceId(9)}`, undefined, null)?.status).toBe(404);
    expect(send(invoicing, "GET", `${INVOICES}/no-es-un-id`, undefined, null)?.status).toBe(400);
    const failing = build({ reads: "failing-first" }).invoicing;
    expect(send(failing, "GET", INVOICES, undefined, null)?.status).toBe(500);
  });

  it("does not answer a method the operation does not have", () => {
    const { invoicing } = build();

    expect(send(invoicing, "DELETE", `${INVOICES}/${invoiceId(1)}`, undefined, null)).toBeUndefined();
    expect(send(invoicing, "PUT", INVOICES, undefined, null)).toBeUndefined();
  });
});

describe("the reversal of an invoiced payment", () => {
  const REQUEST = { reason: "El cobro se registró dos veces por un error de captura" };
  const reverse = (payments: PaymentsModel, id: string) =>
    payments.handle({ method: "POST", path: `/api/v1/payments/${id}/reversal-requests`, query: new URLSearchParams(), body: REQUEST, headers: { "idempotency-key": "rev-1" } });

  it("is refused with 409 payment-invoiced once the payment has its invoice, and a payment with no invoice is reversed as before", () => {
    const { invoicing, payments } = build();
    expect(reverse(payments, PAYMENT)?.status).toBe(201);

    const other = build();
    send(other.invoicing, "POST", INVOICES, ISSUE);
    const refused = reverse(other.payments, PAYMENT);

    expect(refused?.status).toBe(409);
    expect(code(refused)).toBe("payment-invoiced");
    expect(invoicing.invoices()).toHaveLength(0);
  });
});
