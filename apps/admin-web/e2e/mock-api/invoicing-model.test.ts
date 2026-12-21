import { describe, expect, it } from "vitest";
import { createInvoicingModel, DEFAULT_INVOICING, FAILING_READS, INVOICING_BASE, type InvoicingModel } from "./invoicing-model.ts";
import { CAI_IDS, caiRangeId, ME, OTHER } from "./invoicing-seed.ts";

// The simulated CAI ranges: the refusals the real server gives (an overlap whatever the status, the person who registered a range activating it, a range
// that is not in the state of the decision, the single active range, a reason out of bounds), the list the server serves, and the fixed consumption the
// page only shows. Fictitious data only. The real rules are the backend's.
const NOW = () => new Date("2026-12-19T18:00:00Z");
const BASE = `${INVOICING_BASE}/cai-ranges`;

const build = (override: Partial<typeof DEFAULT_INVOICING> = {}): InvoicingModel => createInvoicingModel({ ...DEFAULT_INVOICING, ...override }, NOW);
const send = (target: InvoicingModel, method: string, path: string, body?: unknown, query = "") =>
  target.handle({ method, path, query: new URLSearchParams(query), body });
const code = (response: { body?: unknown } | undefined): string => ((response?.body as { type?: string } | undefined)?.type ?? "").split("/").pop() ?? "";
const bodyOf = (response: { body?: unknown } | undefined) => response?.body as Record<string, unknown>;
const itemsOf = (response: { body?: unknown } | undefined) => bodyOf(response)["items"] as { cai: string; status: string }[];
const registration = (override: Record<string, unknown> = {}) => ({
  cai: "Z9Y8X7-W6V5U4",
  documentType: "invoice",
  establishmentCode: "003",
  emissionPointCode: "001",
  rangeFrom: 1,
  rangeTo: 500,
  authorizedOn: "2026-12-01",
  issuanceDeadline: "2027-06-01",
  ...override,
});

describe("the list of CAI ranges", () => {
  it("serves the ranges by the nearest deadline first, the order of the server when none is asked", () => {
    const target = build();

    const all = send(target, "GET", BASE);

    expect(itemsOf(all).map((row) => row.cai)).toEqual(["B9C8D7-E6F5A4", "N4P5Q6-R7S8T9", "G7H8J9-K1L2M3", "J2K3L4-M5N6P7", "U1V2W3-X4Y5Z6", "A1B2C3-D4E5F6"]);
    expect(bodyOf(all)).toMatchObject({ page: 0, size: 50, total: 6 });
  });

  it("orders by the field and the direction asked, and pages as the server does", () => {
    const target = build();

    const latest = send(target, "GET", BASE, undefined, "sort=issuanceDeadline,desc&size=2");
    const second = send(target, "GET", BASE, undefined, "sort=issuanceDeadline,desc&size=2&page=1");

    expect(itemsOf(latest).map((row) => row.cai)).toEqual(["A1B2C3-D4E5F6", "U1V2W3-X4Y5Z6"]);
    expect(itemsOf(second).map((row) => row.cai)).toEqual(["J2K3L4-M5N6P7", "G7H8J9-K1L2M3"]);
    expect(bodyOf(second)).toMatchObject({ page: 1, size: 2, total: 6 });
  });

  it("filters by the status a range shows", () => {
    const target = build();

    expect(itemsOf(send(target, "GET", BASE, undefined, "status=pending")).map((row) => row.cai)).toEqual(["J2K3L4-M5N6P7", "A1B2C3-D4E5F6"]);
    expect(itemsOf(send(target, "GET", BASE, undefined, "status=expired")).map((row) => row.cai)).toEqual(["B9C8D7-E6F5A4"]);
    expect(bodyOf(send(target, "GET", BASE, undefined, "status=exhausted"))).toMatchObject({ items: [], total: 0 });
  });

  it("refuses a page, a size, a sort or a status out of bounds with 400", () => {
    const target = build();

    for (const query of ["page=-1", "size=0", "size=201", "sort=cai,asc", "sort=issuanceDeadline,up", "sort=issuanceDeadline,asc,x", "status=archived"]) {
      expect(code(send(target, "GET", BASE, undefined, query)), query).toBe("validation-failed");
    }
  });

  it("answers the figures the server computes as the fixed values of the row, with the totals read from its numbers", () => {
    const target = build();

    const active = bodyOf(send(target, "GET", `${BASE}/${CAI_IDS.active}`));

    expect(active["consumption"]).toEqual({
      total: 1000,
      consumed: 700,
      remaining: 300,
      percentConsumed: "70.00",
      daysRemaining: 102,
      consumptionLevel: "informative",
      deadlineLevel: "none",
      alertLevel: "informative",
    });
    expect(bodyOf(send(target, "GET", `${BASE}/${CAI_IDS.critical}`))["consumption"]).toMatchObject({ percentConsumed: "95.00", alertLevel: "critical", daysRemaining: 12 });
  });

  it("starts empty when the scenario says so, and fails the first reads and then recovers", () => {
    expect(bodyOf(send(build({ seed: "empty" }), "GET", BASE))).toMatchObject({ items: [], total: 0 });

    const failing = build({ reads: "failing-first" });
    for (let read = 0; read < FAILING_READS; read += 1) expect(code(send(failing, "GET", BASE))).toBe("internal-error");
    expect(send(failing, "GET", BASE)?.status).toBe(200);
  });
});

describe("the detail of a CAI range", () => {
  it("answers the range, and 404 for one that does not exist and 400 for an identifier that is not one", () => {
    const target = build();

    expect(bodyOf(send(target, "GET", `${BASE}/${CAI_IDS.suspended}`))).toMatchObject({ status: "suspended", suspensionReason: "Autorización devuelta al SAR para corregir los datos." });
    expect(code(send(target, "GET", `${BASE}/${caiRangeId(99)}`))).toBe("resource-not-found");
    expect(code(send(target, "GET", `${BASE}/not-an-id`))).toBe("validation-failed");
  });

  it("leaves a path or a method that is not an operation to the server", () => {
    const target = build();

    expect(send(target, "GET", `${INVOICING_BASE}/other`)).toBeUndefined();
    expect(send(target, "DELETE", `${BASE}/${CAI_IDS.pending}`)).toBeUndefined();
    expect(send(target, "PUT", BASE)).toBeUndefined();
    expect(send(target, "GET", `${BASE}/${CAI_IDS.pending}/activation`)).toBeUndefined();
  });
});

describe("registering a CAI range", () => {
  it("is born pending, registered by the person, with the first number still to assign", () => {
    const target = build();

    const created = send(target, "POST", BASE, registration({ rangeFrom: 41, rangeTo: 41 }));

    expect(created?.status).toBe(201);
    expect(bodyOf(created)).toMatchObject({ status: "pending", registeredBy: ME, currentNumber: 40, rangeFrom: 41, rangeTo: 41, activatedBy: null, version: 0 });
    expect(bodyOf(created)["consumption"]).toMatchObject({ total: 1, consumed: 0, remaining: 1, percentConsumed: "0.00", alertLevel: "none" });
    expect(itemsOf(send(target, "GET", BASE)).map((row) => row.cai)).toContain("Z9Y8X7-W6V5U4");
  });

  it("takes a range of a single number and the highest number a browser reads exactly", () => {
    const target = build();

    expect(send(target, "POST", BASE, registration({ rangeFrom: 7, rangeTo: 7 }))?.status).toBe(201);
    expect(send(target, "POST", BASE, registration({ emissionPointCode: "002", rangeFrom: 9007199254740991, rangeTo: 9007199254740991 }))?.status).toBe(201);
    expect(code(send(target, "POST", BASE, registration({ emissionPointCode: "003", rangeFrom: 1, rangeTo: 9007199254740992 })))).toBe("validation-failed");
  });

  it("refuses a last number before the first, a deadline that is not after the authorization, and a day out of the window", () => {
    const target = build();

    expect(code(send(target, "POST", BASE, registration({ rangeFrom: 10, rangeTo: 9 })))).toBe("validation-failed");
    expect(code(send(target, "POST", BASE, registration({ authorizedOn: "2026-12-01", issuanceDeadline: "2026-12-01" })))).toBe("validation-failed");
    const early = send(target, "POST", BASE, registration({ authorizedOn: "1999-12-31" }));
    expect(bodyOf(early)["errors"]).toEqual([{ field: "authorizedOn", reason: "invalid" }]);
    const late = send(target, "POST", BASE, registration({ issuanceDeadline: "2101-01-01" }));
    expect(bodyOf(late)["errors"]).toEqual([{ field: "issuanceDeadline", reason: "invalid" }]);
    expect(target.ranges()).toHaveLength(6);
  });

  it("refuses a zero, a missing field, a CAI or a code outside the provisional alphabet, and a document type that does not exist", () => {
    const target = build();

    for (const bad of [{ rangeFrom: 0 }, { rangeTo: 0 }, { cai: "" }, { cai: "A B" }, { establishmentCode: "00-1" }, { emissionPointCode: "" }, { documentType: "ticket" }]) {
      expect(code(send(target, "POST", BASE, registration(bad))), JSON.stringify(bad)).toBe("validation-failed");
    }
    expect(code(send(target, "POST", BASE, undefined))).toBe("validation-failed");
    expect(target.ranges()).toHaveLength(6);
  });

  it("refuses an overlap, partial or total, whatever the status of the other range, and only for the same establishment, emission point and document type", () => {
    const target = build();

    // Partial overlap with the pending range, total overlap with the active one, and the suspended one blocks too.
    expect(code(send(target, "POST", BASE, registration({ establishmentCode: "001", emissionPointCode: "001", rangeFrom: 1000, rangeTo: 1500 })))).toBe("cai-range-overlap");
    expect(code(send(target, "POST", BASE, registration({ establishmentCode: "001", emissionPointCode: "002", rangeFrom: 100, rangeTo: 200 })))).toBe("cai-range-overlap");
    expect(code(send(target, "POST", BASE, registration({ documentType: "credit_note", establishmentCode: "001", emissionPointCode: "001", rangeFrom: 500, rangeTo: 600 })))).toBe("cai-range-overlap");
    // The same numbers in another document type, another emission point or another establishment do not overlap, and a range that touches none is fine.
    expect(send(target, "POST", BASE, registration({ documentType: "receipt", establishmentCode: "001", emissionPointCode: "001", rangeFrom: 1, rangeTo: 1000 }))?.status).toBe(201);
    expect(send(target, "POST", BASE, registration({ establishmentCode: "001", emissionPointCode: "001", rangeFrom: 1001, rangeTo: 2000 }))?.status).toBe(201);
    expect(code(send(target, "POST", BASE, registration({ establishmentCode: "001", emissionPointCode: "001", rangeFrom: 2000, rangeTo: 2001 })))).toBe("cai-range-overlap");
  });

  it("refuses every write with 403 when the person cannot write, and changes nothing", () => {
    const target = build({ writes: "forbidden" });

    expect(code(send(target, "POST", BASE, registration()))).toBe("forbidden");
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.pending}/activation`))).toBe("forbidden");
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.pending}/suspension`, { reason: "Motivo de prueba" }))).toBe("forbidden");
    expect(send(target, "GET", BASE)?.status).toBe(200);
    expect(target.ranges().map((row) => row.status)).toEqual(["pending", "active", "active", "suspended", "expired", "pending"]);
  });
});

describe("activating a CAI range", () => {
  it("activates a range another account registered, recording who activated it, and the list shows it active", () => {
    const target = build();

    const activated = send(target, "POST", `${BASE}/${CAI_IDS.pending}/activation`);

    expect(activated?.status).toBe(200);
    expect(bodyOf(activated)).toMatchObject({ status: "active", activatedBy: ME, registeredBy: OTHER, version: 1 });
    expect(bodyOf(activated)["activatedAt"]).toBe("2026-12-19T18:00:00.000Z");
    expect(itemsOf(send(target, "GET", BASE, undefined, "status=active")).map((row) => row.cai)).toContain("A1B2C3-D4E5F6");
  });

  it("refuses the person who registered the range, with 403 self-approval-forbidden, and the range stays pending", () => {
    const target = build();
    const own = bodyOf(send(target, "POST", BASE, registration()));

    const refused = send(target, "POST", `${BASE}/${String(own["id"])}/activation`);

    expect(refused?.status).toBe(403);
    expect(code(refused)).toBe("self-approval-forbidden");
    expect(bodyOf(send(target, "GET", `${BASE}/${String(own["id"])}`))).toMatchObject({ status: "pending", activatedBy: null });
  });

  it("refuses a range that is not pending, once activated it cannot be activated again, with 409 invalid-cai-range-state", () => {
    const target = build();

    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.active}/activation`))).toBe("invalid-cai-range-state");
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.suspended}/activation`))).toBe("invalid-cai-range-state");
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.expired}/activation`))).toBe("invalid-cai-range-state");
    expect(send(target, "POST", `${BASE}/${CAI_IDS.pending}/activation`)?.status).toBe(200);
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.pending}/activation`))).toBe("invalid-cai-range-state");
  });

  it("refuses a pending range that is past its deadline, with 409 cai-range-expired, after the dual control", () => {
    const target = build();
    // A pending range past its deadline: the seed's expired range was active, so make the one that shows expired a pending one.
    const late = target.ranges().find((row) => row.id === CAI_IDS.expired);
    if (late === undefined) throw new Error("the seed lost its expired range");
    Object.assign(late, { activatedBy: null, activatedAt: null });

    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.expired}/activation`))).toBe("cai-range-expired");
    Object.assign(late, { registeredBy: ME });
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.expired}/activation`))).toBe("self-approval-forbidden");
  });

  it("refuses a second active range for the same establishment, emission point and document type, with 409 cai-range-active-exists", () => {
    const target = build();

    const refused = send(target, "POST", `${BASE}/${CAI_IDS.conflicting}/activation`);

    expect(code(refused)).toBe("cai-range-active-exists");
    expect(bodyOf(send(target, "GET", `${BASE}/${CAI_IDS.conflicting}`))).toMatchObject({ status: "pending" });
    // Once the active one is suspended, the other can take its place.
    expect(send(target, "POST", `${BASE}/${CAI_IDS.active}/suspension`, { reason: "Se reemplaza por el rango siguiente." })?.status).toBe(200);
    expect(send(target, "POST", `${BASE}/${CAI_IDS.conflicting}/activation`)?.status).toBe(200);
  });

  it("answers 404 for a range that does not exist", () => {
    expect(code(send(build(), "POST", `${BASE}/${caiRangeId(99)}/activation`))).toBe("resource-not-found");
  });
});

describe("suspending a CAI range", () => {
  it("suspends a pending or an active range with the reason, who and when, and there is no way back", () => {
    const target = build();

    const suspended = send(target, "POST", `${BASE}/${CAI_IDS.active}/suspension`, { reason: "Se perdió el talonario físico." });

    expect(suspended?.status).toBe(200);
    expect(bodyOf(suspended)).toMatchObject({ status: "suspended", suspendedBy: ME, suspensionReason: "Se perdió el talonario físico.", version: 1 });
    expect(send(target, "POST", `${BASE}/${CAI_IDS.pending}/suspension`, { reason: "Autorización con datos errados." })?.status).toBe(200);
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.active}/suspension`, { reason: "Otra vez." }))).toBe("invalid-cai-range-state");
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.active}/activation`))).toBe("invalid-cai-range-state");
  });

  it("refuses a missing, blank, too long or control-character reason with 400 and keeps the range as it was", () => {
    const target = build();

    for (const reason of [undefined, "", "   ", "x".repeat(501), "con\nsalto"]) {
      expect(code(send(target, "POST", `${BASE}/${CAI_IDS.pending}/suspension`, reason === undefined ? {} : { reason })), String(reason)).toBe("validation-failed");
    }
    expect(send(target, "POST", `${BASE}/${CAI_IDS.pending}/suspension`, { reason: "x".repeat(500) })?.status).toBe(200);
  });

  it("refuses a range that is suspended, expired or does not exist", () => {
    const target = build();

    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.suspended}/suspension`, { reason: "Ya estaba suspendido." }))).toBe("invalid-cai-range-state");
    expect(code(send(target, "POST", `${BASE}/${CAI_IDS.expired}/suspension`, { reason: "Ya estaba vencido." }))).toBe("invalid-cai-range-state");
    expect(code(send(target, "POST", `${BASE}/${caiRangeId(99)}/suspension`, { reason: "No existe." }))).toBe("resource-not-found");
  });
});
