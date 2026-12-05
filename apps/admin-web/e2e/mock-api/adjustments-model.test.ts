import { describe, expect, it } from "vitest";
import { ADJUSTMENT_IDS, createAdjustmentsModel, DEFAULT_ADJUSTMENTS, OTHER_ACCOUNT, type AdjustmentsModel } from "./adjustments-model.ts";
import { chargeIdOf, createChargeVoidModel, DEFAULT_CHARGE_VOID } from "./charge-void-model.ts";
import { SESSION_ACCOUNT } from "./session-model.ts";
import { createStatementModel, DEFAULT_STATEMENT } from "./statement-model.ts";
import { createStudentsModel, DEFAULT_STUDENTS } from "./students-model.ts";
import { studentId } from "./students-seed.ts";

// The simulated adjustment requests: the page the inbox serves (status derived from the decision and the clock, order, paging, validation), the request
// (an amount above zero, in the currency of the charge, up to what is outstanding; the Idempotency-Key kept per request), the four-eyes refusals (the
// requester cannot decide, a decided or expired request cannot be decided again) and the approval, which takes the amount off the charge and adds the
// ADJUSTMENT line to the statement. The clock is fixed.
const NOW = () => new Date("2026-11-18T18:00:00Z");
const students = createStudentsModel(DEFAULT_STUDENTS);
const BASE = "/api/v1/charges/adjustment-requests";
const REASON = "Se cobró de más por un error de captura en la caja";
/** The first seeded charge of student 1: September 2026, L 1,150.00. */
const CHARGE = chargeIdOf(1, 0);

function setup(override: Partial<typeof DEFAULT_ADJUSTMENTS> = {}) {
  const charges = createChargeVoidModel(DEFAULT_CHARGE_VOID, { students }, NOW);
  const statement = createStatementModel(DEFAULT_STATEMENT, { students }, NOW);
  const model = createAdjustmentsModel({ ...DEFAULT_ADJUSTMENTS, ...override }, { students, charges, statement }, NOW);
  return { model, charges, statement };
}

interface Row {
  id: string;
  status: string;
  requestedBy: string;
  chargeId: string;
  studentCode?: string;
  conceptName?: string;
  periodLabel?: string;
  amount: { amount: string; currency: string };
  decision?: { kind: string; reason?: string; ledgerTransactionId?: string };
}
const send = (target: AdjustmentsModel, method: string, path: string, options: { query?: string; body?: unknown; key?: string | null } = {}) =>
  target.handle({ method, path, query: new URLSearchParams(options.query ?? ""), body: options.body, headers: { "idempotency-key": options.key === null ? undefined : (options.key ?? "key-1") } });
const rowOf = (response: { body?: unknown } | undefined): Row => response?.body as Row;
const pageOf = (response: { body?: unknown } | undefined): { items: Row[]; total: number } => response?.body as { items: Row[]; total: number };
const codeOf = (response: { body?: unknown } | undefined): string => (response?.body as { type: string }).type.split("/").at(-1) ?? "";
const fieldsOf = (response: { body?: unknown } | undefined) => (response?.body as { errors: { field: string; reason: string }[] }).errors;
const request = (override: Record<string, unknown> = {}) => ({ chargeId: CHARGE, amount: { amount: "100.00", currency: "HNL" }, reason: REASON, ...override });
const chargeRow = (charges: ReturnType<typeof setup>["charges"], id = CHARGE) => {
  const page = charges.handle({ method: "GET", path: `/api/v1/charges/students/${studentId(1)}/charges`, query: new URLSearchParams(), headers: { "idempotency-key": undefined } });
  return (page?.body as { items: { id: string; outstanding: { amount: string }; adjusted: { amount: string }; total: { amount: string } }[] }).items.find((row) => row.id === id);
};

describe("the inbox of requests", () => {
  it("serves the seeded requests newest first, with the status derived from the decision and the clock, and the words of the charge", () => {
    const { model } = setup();

    const page = pageOf(send(model, "GET", BASE));

    expect(page.total).toBe(3);
    expect(page.items.map((row) => row.status)).toEqual(["PENDING", "REJECTED", "EXPIRED"]);
    expect(page.items[0]).toMatchObject({ requestedBy: OTHER_ACCOUNT, chargeId: CHARGE, studentCode: "E-000001", conceptName: "Colegiatura", periodLabel: "2026-09", amount: { amount: "100.00", currency: "HNL" } });
  });

  it("filters by status, orders by amount, pages on the server, and refuses what does not hold", () => {
    const { model } = setup();

    expect(pageOf(send(model, "GET", BASE, { query: "status=PENDING" })).items.map((row) => row.id)).toEqual([ADJUSTMENT_IDS.pending]);
    expect(pageOf(send(model, "GET", BASE, { query: "sort=amount,asc" })).items.map((row) => row.amount.amount)).toEqual(["50.00", "75.00", "100.00"]);
    const second = pageOf(send(model, "GET", BASE, { query: "page=1&size=2" }));
    expect(second.total).toBe(3);
    expect(second.items).toHaveLength(1);
    expect(fieldsOf(send(model, "GET", BASE, { query: "status=NOPE&sort=total,asc&page=-1&size=500" })).map((error) => error.field)).toEqual(["status", "sort", "page", "size"]);
  });

  it("filters by student", () => {
    const { model } = setup();

    expect(pageOf(send(model, "GET", BASE, { query: `studentId=${studentId(1)}` })).total).toBe(3);
    expect(pageOf(send(model, "GET", BASE, { query: `studentId=${studentId(2)}` })).total).toBe(0);
  });

  it("serves an empty page when the scenario has no requests, and reads one request or says it is not there", () => {
    expect(pageOf(send(setup({ seed: "empty" }).model, "GET", BASE)).total).toBe(0);
    const { model } = setup();
    expect(rowOf(send(model, "GET", `${BASE}/${ADJUSTMENT_IDS.rejected}`)).decision).toMatchObject({ kind: "REJECTED", reason: expect.any(String) as string });
    expect(codeOf(send(model, "GET", `${BASE}/00000000-0000-4000-8000-00000000ffff`))).toBe("resource-not-found");
  });

  it("fails the first reads of a scenario that is told to, and then recovers", () => {
    const { model } = setup({ reads: "failing-first" });

    expect([1, 2, 3].map(() => send(model, "GET", BASE)?.status)).toEqual([500, 500, 500]);
    expect(send(model, "GET", BASE)?.status).toBe(200);
  });
});

describe("the request of an adjustment", () => {
  it("is born pending in the name of the session, with the amount as sent and the words of the charge, and does not change the charge", () => {
    const { model, charges } = setup();

    const response = send(model, "POST", BASE, { body: request() });

    expect(response?.status).toBe(201);
    expect(rowOf(response)).toMatchObject({ status: "PENDING", requestedBy: SESSION_ACCOUNT, chargeId: CHARGE, amount: { amount: "100.00", currency: "HNL" }, conceptName: "Colegiatura" });
    expect(chargeRow(charges)).toMatchObject({ outstanding: { amount: "1150.00" }, adjusted: { amount: "0.00" } });
    expect(pageOf(send(model, "GET", BASE)).total).toBe(4);
  });

  it("answers the same key and the same body with the same request, and the same key with another body with 422", () => {
    const { model } = setup();

    const first = send(model, "POST", BASE, { body: request(), key: "key-a" });
    const again = send(model, "POST", BASE, { body: request(), key: "key-a" });
    const other = send(model, "POST", BASE, { body: request({ amount: { amount: "50.00", currency: "HNL" } }), key: "key-a" });

    expect(rowOf(again).id).toBe(rowOf(first).id);
    expect(pageOf(send(model, "GET", BASE)).total).toBe(4);
    expect(other?.status).toBe(422);
    expect(codeOf(other)).toBe("idempotency-payload-mismatch");
  });

  it("asks for the Idempotency-Key", () => {
    expect(codeOf(send(setup().model, "POST", BASE, { body: request(), key: null }))).toBe("idempotency-key-missing");
  });

  it.each([
    ["zero", "0.00", "positive"],
    ["more than two decimals", "10.123", "pattern"],
    ["text", "abc", "pattern"],
    ["negative", "-5.00", "pattern"],
  ])("refuses an amount that is %s, in the nested field of the amount", (_name, amount, reason) => {
    const response = send(setup().model, "POST", BASE, { body: request({ amount: { amount, currency: "HNL" } }) });

    expect(response?.status).toBe(400);
    expect(fieldsOf(response)).toEqual([{ field: "amount.amount", reason }]);
  });

  it("refuses a reason that is too short, too long or has a line break, and a body with no charge", () => {
    const { model } = setup();

    expect(fieldsOf(send(model, "POST", BASE, { body: request({ reason: "corto" }) }))).toEqual([{ field: "reason", reason: "size" }]);
    expect(fieldsOf(send(model, "POST", BASE, { body: request({ reason: "x".repeat(501) }) }))).toEqual([{ field: "reason", reason: "size" }]);
    expect(fieldsOf(send(model, "POST", BASE, { body: request({ reason: `${"x".repeat(20)}\nsegunda` }) }))).toEqual([{ field: "reason", reason: "pattern" }]);
    expect(fieldsOf(send(model, "POST", BASE, { body: request({ chargeId: undefined }) }))).toEqual([{ field: "chargeId", reason: "invalid" }]);
  });

  it("refuses a charge that is not there (404), a voided one (409 charge-not-adjustable) and a currency that is not the one of the charge", () => {
    const { model, charges } = setup();
    expect(codeOf(send(model, "POST", BASE, { body: request({ chargeId: "00000000-0000-4000-8000-00000000ffff" }) }))).toBe("resource-not-found");
    expect(fieldsOf(send(model, "POST", BASE, { body: request({ amount: { amount: "100.00", currency: "USD" } }) }))).toEqual([{ field: "amount.currency", reason: "invalid" }]);

    charges.handle({ method: "POST", path: `/api/v1/charges/${CHARGE}/void`, query: new URLSearchParams(), body: { reason: "Cargo generado dos veces por error del proceso" }, headers: { "idempotency-key": "void-1" } });

    expect(codeOf(send(model, "POST", BASE, { body: request() }))).toBe("charge-not-adjustable");
  });

  it("takes an amount equal to what is outstanding and refuses one cent more (409 adjustment-exceeds-balance)", () => {
    const { model } = setup();

    expect(send(model, "POST", BASE, { body: request({ amount: { amount: "1150.00", currency: "HNL" } }), key: "all" })?.status).toBe(201);
    const over = send(model, "POST", BASE, { body: request({ amount: { amount: "1150.01", currency: "HNL" } }), key: "over" });

    expect(over?.status).toBe(409);
    expect(codeOf(over)).toBe("adjustment-exceeds-balance");
  });

  it("answers 403 to a person who may not request", () => {
    expect(send(setup({ writes: "forbidden" }).model, "POST", BASE, { body: request() })?.status).toBe(403);
  });
});

describe("the decision on a request", () => {
  it("refuses the account that made the request, and says it before anything else (403 self-approval-forbidden)", () => {
    const { model } = setup();
    const own = rowOf(send(model, "POST", BASE, { body: request(), key: "key-own" }));

    expect(codeOf(send(model, "POST", `${BASE}/${own.id}/approve`))).toBe("self-approval-forbidden");
    expect(send(model, "POST", `${BASE}/${own.id}/reject`, { body: { reason: REASON }, key: "key-2" })?.status).toBe(403);
    expect(rowOf(send(model, "GET", `${BASE}/${own.id}`)).status).toBe("PENDING");
  });

  it("approves the request of another account: the amount comes off the charge (the total stays) and the statement shows the ADJUSTMENT line", () => {
    const { model, charges, statement } = setup();

    const response = send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`);

    expect(response?.status).toBe(200);
    expect(rowOf(response)).toMatchObject({ status: "APPROVED", decision: { kind: "APPROVED" } });
    expect(rowOf(response).decision?.ledgerTransactionId).toMatch(/^[0-9a-f-]{36}$/);
    expect(chargeRow(charges)).toMatchObject({ total: { amount: "1150.00" }, adjusted: { amount: "100.00" }, outstanding: { amount: "1050.00" } });
    const lines = (statement.handle({ method: "GET", path: `/api/v1/charges/students/${studentId(1)}/statement`, query: new URLSearchParams() })?.body as { sections: { lines: { kind: string; credit: { amount: string }; reason?: string }[] }[] }).sections[0]?.lines ?? [];
    expect(lines.filter((line) => line.kind === "ADJUSTMENT")).toEqual([expect.objectContaining({ credit: { amount: "100.00", currency: "HNL" }, reason: "Cobro duplicado de la colegiatura de septiembre" })]);
  });

  it("answers the same key with the same approval and does not adjust twice, and another key on a decided request with 409 adjustment-already-decided", () => {
    const { model, charges } = setup();

    const first = send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`, { key: "key-a" });
    const again = send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`, { key: "key-a" });
    const other = send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`, { key: "key-b" });

    expect(again?.body).toEqual(first?.body);
    expect(codeOf(other)).toBe("adjustment-already-decided");
    expect(chargeRow(charges)?.adjusted.amount).toBe("100.00");
  });

  it("refuses an expired request and a rejected one", () => {
    const { model } = setup();

    expect(codeOf(send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.expired}/approve`))).toBe("approval-expired");
    expect(codeOf(send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.rejected}/approve`, { key: "key-2" }))).toBe("adjustment-already-decided");
  });

  it("refuses to approve an amount that a payment applied after the request left above the balance (409 adjustment-exceeds-balance), and leaves it pending", () => {
    const { model, charges } = setup();
    // The request asks for 100.00 of the 1,150.00 owed; before it is decided a payment covers 1,100.00, which leaves 50.00.
    charges.cover(CHARGE, 110_000);

    const refused = send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`);

    expect(refused?.status).toBe(409);
    expect(codeOf(refused)).toBe("adjustment-exceeds-balance");
    expect(rowOf(send(model, "GET", `${BASE}/${ADJUSTMENT_IDS.pending}`)).status).toBe("PENDING");
    expect(chargeRow(charges)).toMatchObject({ adjusted: { amount: "0.00" }, outstanding: { amount: "50.00" } });
  });

  it("refuses to approve an adjustment on a charge voided after the request (409 charge-not-adjustable)", () => {
    const { model, charges } = setup();
    charges.handle({ method: "POST", path: `/api/v1/charges/${CHARGE}/void`, query: new URLSearchParams(), body: { reason: "Cargo generado dos veces por error del proceso" }, headers: { "idempotency-key": "void-1" } });

    expect(codeOf(send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`))).toBe("charge-not-adjustable");
  });

  it("rejects with a reason of 20 to 500 characters and changes nothing in the charge", () => {
    const { model, charges } = setup();

    expect(fieldsOf(send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/reject`, { body: { reason: "corto" } }))).toEqual([{ field: "reason", reason: "size" }]);
    const response = send(model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/reject`, { body: { reason: "El cobro estaba bien y no corresponde ajustarlo" }, key: "key-2" });

    expect(rowOf(response)).toMatchObject({ status: "REJECTED", decision: { kind: "REJECTED", reason: "El cobro estaba bien y no corresponde ajustarlo" } });
    expect(chargeRow(charges)).toMatchObject({ adjusted: { amount: "0.00" }, outstanding: { amount: "1150.00" } });
  });

  it("answers 404 to a request that is not there, and 403 to a person who may not decide", () => {
    expect(codeOf(send(setup().model, "POST", `${BASE}/00000000-0000-4000-8000-00000000ffff/approve`))).toBe("resource-not-found");
    expect(send(setup({ writes: "forbidden" }).model, "POST", `${BASE}/${ADJUSTMENT_IDS.pending}/approve`)?.status).toBe(403);
  });

  it("does not answer a path that is not one of its operations", () => {
    expect(send(setup().model, "GET", "/api/v1/charges/plans")).toBeUndefined();
    expect(send(setup().model, "DELETE", BASE)).toBeUndefined();
  });
});

describe("the acceptance scenario", () => {
  it("holds a charge of L 1,500.00 for student 1 and a pending request of L 100.00 by another account; approving it leaves L 1,400.00 outstanding", () => {
    const { model, charges } = setup({ seed: "acceptance" });
    const pending = pageOf(send(model, "GET", BASE, { query: "status=PENDING" }));
    expect(pending.total).toBe(1);
    const [only] = pending.items;
    expect(only).toMatchObject({ requestedBy: OTHER_ACCOUNT, amount: { amount: "100.00", currency: "HNL" }, conceptName: "Matrícula anual" });
    expect(chargeRow(charges, only?.chargeId)).toMatchObject({ total: { amount: "1500.00" }, outstanding: { amount: "1500.00" } });

    send(model, "POST", `${BASE}/${only?.id ?? ""}/approve`);

    expect(chargeRow(charges, only?.chargeId)).toMatchObject({ total: { amount: "1500.00" }, adjusted: { amount: "100.00" }, outstanding: { amount: "1400.00" } });
  });
});
