import { describe, expect, it } from "vitest";
import { createCatalogModel, DEFAULT_CATALOG } from "./catalog-model.ts";
import { conceptId } from "./catalog-seed.ts";
import { createChargeVoidModel, DEFAULT_CHARGE_VOID } from "./charge-void-model.ts";
import { createManualChargesModel, DEFAULT_MANUAL_CHARGES, MANUAL_CHARGE_IDS, OTHER_ACCOUNT, type ManualChargesModel } from "./manual-charges-model.ts";
import { SESSION_ACCOUNT } from "./session-model.ts";
import { createStudentsModel, DEFAULT_STUDENTS } from "./students-model.ts";
import { studentId } from "./students-seed.ts";

// The simulated manual charge requests: the page the inbox serves (status derived from the decision and the clock, order, paging, validation), the
// request (the tax and the total computed by the simulator, the Idempotency-Key kept per request), the four-eyes refusals (the requester cannot decide,
// a decided or expired request cannot be decided again) and the approval, which creates a MANUAL charge in the list of the student. The clock is fixed.
const NOW = () => new Date("2026-11-18T18:00:00Z");
const students = createStudentsModel(DEFAULT_STUDENTS);
const catalog = createCatalogModel(DEFAULT_CATALOG);
const BASE = "/api/v1/charges/manual-charge-requests";
const REASON = "El estudiante perdió su carné y necesita uno nuevo";

function setup(override: Partial<typeof DEFAULT_MANUAL_CHARGES> = {}) {
  const charges = createChargeVoidModel({ ...DEFAULT_CHARGE_VOID, seed: "empty" }, { students }, NOW);
  const model = createManualChargesModel({ ...DEFAULT_MANUAL_CHARGES, ...override }, { students, concepts: () => catalog.rows(), charges }, NOW);
  return { model, charges };
}

interface Row {
  id: string;
  status: string;
  requestedBy: string;
  base: { amount: string; currency: string };
  tax: { amount: string; currency: string };
  total: { amount: string; currency: string };
  decision?: { kind: string; chargeId?: string };
}
const send = (target: ManualChargesModel, method: string, path: string, options: { query?: string; body?: unknown; key?: string | null } = {}) =>
  target.handle({ method, path, query: new URLSearchParams(options.query ?? ""), body: options.body, headers: { "idempotency-key": options.key === null ? undefined : (options.key ?? "key-1") } });
const rowOf = (response: { body?: unknown } | undefined): Row => response?.body as Row;
const pageOf = (response: { body?: unknown } | undefined): { items: Row[]; total: number } => response?.body as { items: Row[]; total: number };
const codeOf = (response: { body?: unknown } | undefined): string => (response?.body as { type: string }).type.split("/").at(-1) ?? "";
const request = (override: Record<string, unknown> = {}) => ({
  studentId: studentId(1),
  paymentConceptId: conceptId(1),
  periodStart: "2026-12-01",
  dueOn: "2026-12-10",
  amount: { amount: "500.00", currency: "HNL" },
  reason: REASON,
  ...override,
});

describe("the inbox of requests", () => {
  it("serves the seeded requests newest first, with the status derived from the decision and the clock", () => {
    const { model } = setup();

    const page = pageOf(send(model, "GET", BASE));

    expect(page.total).toBe(3);
    expect(page.items.map((row) => row.status)).toEqual(["PENDING", "REJECTED", "EXPIRED"]);
    expect(page.items[0]?.requestedBy).toBe(OTHER_ACCOUNT);
  });

  it("filters by status, pages and orders on the server, and refuses what does not hold", () => {
    const { model } = setup();

    expect(pageOf(send(model, "GET", BASE, { query: "status=EXPIRED" })).items.map((row) => row.status)).toEqual(["EXPIRED"]);
    expect(pageOf(send(model, "GET", BASE, { query: "size=1&page=1" })).items).toHaveLength(1);
    expect(send(model, "GET", BASE, { query: "status=NOPE" })?.status).toBe(400);
    expect(send(model, "GET", BASE, { query: "sort=reason,asc" })?.status).toBe(400);
  });

  it("serves the empty seed as an empty page, and a request by its id or a 404", () => {
    expect(pageOf(send(setup({ seed: "empty" }).model, "GET", BASE)).total).toBe(0);
    const { model } = setup();
    expect(rowOf(send(model, "GET", `${BASE}/${MANUAL_CHARGE_IDS.pending}`)).status).toBe("PENDING");
    expect(send(model, "GET", `${BASE}/${MANUAL_CHARGE_IDS.pending.replace(/1$/, "9")}`)?.status).toBe(404);
  });

  it("fails its first reads when the scenario says so, then recovers", () => {
    const { model } = setup({ reads: "failing-first" });

    expect([1, 2, 3, 4].map(() => send(model, "GET", BASE)?.status)).toEqual([500, 500, 500, 200]);
  });
});

describe("the request of a manual charge", () => {
  it("is born pending with the tax and the total computed by the simulator: none for a concept that is not taxable, the rate of the concept for one that is", () => {
    const { model } = setup();

    const fine = rowOf(send(model, "POST", BASE, { body: request({ paymentConceptId: conceptId(5) }), key: "a" }));
    const tuition = rowOf(send(model, "POST", BASE, { body: request(), key: "b" }));

    expect(fine.status).toBe("PENDING");
    expect([fine.base.amount, fine.tax.amount, fine.total.amount]).toEqual(["500.00", "0.00", "500.00"]);
    expect([tuition.base.amount, tuition.tax.amount, tuition.total.amount]).toEqual(["500.00", "75.00", "575.00"]);
    expect(fine.requestedBy).toBe(SESSION_ACCOUNT);
  });

  it("answers 201, and the same answer for the same key and body, and 422 for the same key with another body", () => {
    const { model } = setup();

    const first = send(model, "POST", BASE, { body: request(), key: "same" });
    const again = send(model, "POST", BASE, { body: request(), key: "same" });
    const other = send(model, "POST", BASE, { body: request({ reason: `${REASON}, y además lo pidió su encargado` }), key: "same" });

    expect(first?.status).toBe(201);
    expect(rowOf(again).id).toBe(rowOf(first).id);
    expect(other?.status).toBe(422);
    expect(codeOf(other)).toBe("idempotency-payload-mismatch");
    expect(pageOf(send(model, "GET", BASE)).total).toBe(4);
  });

  it("refuses a missing key, and answers the fields that do not hold on their fields", () => {
    const { model } = setup();

    expect(codeOf(send(model, "POST", BASE, { body: request(), key: null }))).toBe("idempotency-key-missing");
    const response = send(model, "POST", BASE, {
      body: request({ amount: { amount: "0.00", currency: "HNL" }, periodStart: "2026-12-15", reason: "corto" }),
    });
    expect(response?.status).toBe(400);
    expect((response?.body as { errors: { field: string }[] }).errors.map((error) => error.field).sort()).toEqual(["amount.amount", "periodStart", "reason"]);
    // The due date is inside the month, or up to 28 days after its last day.
    expect(send(model, "POST", BASE, { body: request({ dueOn: "2027-01-28" }), key: "x" })?.status).toBe(201);
    expect(send(model, "POST", BASE, { body: request({ dueOn: "2027-01-29" }), key: "y" })?.status).toBe(400);
    expect(send(model, "POST", BASE, { body: request({ dueOn: "2026-11-30" }), key: "z" })?.status).toBe(400);
  });

  it("refuses an unknown student, an inactive concept and a person without the permission", () => {
    const { model } = setup();

    expect(send(model, "POST", BASE, { body: request({ studentId: "00000000-0000-4000-8000-00000000ffff" }) })?.status).toBe(404);
    expect(codeOf(send(model, "POST", BASE, { body: request({ paymentConceptId: conceptId(6) }) }))).toBe("inactive-reference");
    expect(send(setup({ writes: "forbidden" }).model, "POST", BASE, { body: request() })?.status).toBe(403);
  });
});

describe("the decision of a request", () => {
  it("refuses the requester with 403 self-approval-forbidden, before anything else", () => {
    const { model } = setup();
    const mine = rowOf(send(model, "POST", BASE, { body: request(), key: "a" }));

    expect(codeOf(send(model, "POST", `${BASE}/${mine.id}/approve`, { key: "b" }))).toBe("self-approval-forbidden");
    expect(codeOf(send(model, "POST", `${BASE}/${mine.id}/reject`, { body: { reason: REASON }, key: "c" }))).toBe("self-approval-forbidden");
  });

  it("approves a request of another person: it creates a MANUAL charge in the list of the student, and the same key answers the same approval", () => {
    const { model, charges } = setup();

    const approved = send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/approve`, { key: "k" });
    const again = send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/approve`, { key: "k" });

    expect(approved?.status).toBe(200);
    const row = rowOf(approved);
    expect([row.status, row.decision?.kind]).toEqual(["APPROVED", "APPROVED"]);
    expect(rowOf(again).decision?.chargeId).toBe(row.decision?.chargeId);
    const list = charges.handle({ method: "GET", path: `/api/v1/charges/students/${studentId(1)}/charges`, query: new URLSearchParams(), headers: { "idempotency-key": undefined } });
    const items = (list?.body as { items: { id: string; origin: string; conceptName: string; total: { amount: string } }[] }).items;
    expect(items).toHaveLength(1);
    expect(items[0]).toMatchObject({ id: row.decision?.chargeId, origin: "MANUAL", conceptName: "Multa por retraso", total: { amount: "230.00" } });
  });

  it("refuses to decide twice (409 already decided) and an expired request (409 approval-expired)", () => {
    const { model } = setup();

    send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/approve`, { key: "k1" });
    expect(codeOf(send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/approve`, { key: "k2" }))).toBe("manual-charge-already-decided");
    expect(codeOf(send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.expired}/approve`, { key: "k3" }))).toBe("approval-expired");
  });

  it("rejects with a reason of 20 to 500 characters, and leaves the student with no charge", () => {
    const { model, charges } = setup();

    expect(send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/reject`, { body: { reason: "corto" }, key: "k" })?.status).toBe(400);
    const rejected = send(model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/reject`, { body: { reason: REASON }, key: "k2" });

    expect(rowOf(rejected).status).toBe("REJECTED");
    const list = charges.handle({ method: "GET", path: `/api/v1/charges/students/${studentId(1)}/charges`, query: new URLSearchParams(), headers: { "idempotency-key": undefined } });
    expect((list?.body as { items: unknown[] }).items).toHaveLength(0);
  });

  it("refuses a missing key and a person without the permission", () => {
    expect(codeOf(send(setup().model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/approve`, { key: null }))).toBe("idempotency-key-missing");
    expect(send(setup({ writes: "forbidden" }).model, "POST", `${BASE}/${MANUAL_CHARGE_IDS.pending}/approve`)?.status).toBe(403);
  });
});
