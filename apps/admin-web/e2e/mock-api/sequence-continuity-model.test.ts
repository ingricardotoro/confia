import { describe, expect, it } from "vitest";
import { createInvoicingModel, DEFAULT_INVOICING, INVOICING_BASE, type InvoicingModel, type InvoicingOptions } from "./invoicing-model.ts";
import { CONTINUITY_RANGE } from "./sequence-continuity-model.ts";

// The simulated fiscal sequence continuity (invoicing-sequence-continuity cut): the two read routes with the paging, the order and the two filters the server applies, the four ranges a
// journey needs (calm, with an unjustified gap and a voided number with no decision, closed with unused numbers, and a credit note range with no document), the voided numbers as a server page,
// the refusals (400, 404, 403 and the reads that fail first), and that nothing writes. Fictitious data only. The real rules are the backend's.
const LIST = `${INVOICING_BASE}/sequence-continuity`;
const build = (options: Partial<InvoicingOptions> = {}): InvoicingModel => createInvoicingModel({ ...DEFAULT_INVOICING, ...options });
const get = (model: InvoicingModel, path: string, query = "") => model.handle({ method: "GET", path, query: new URLSearchParams(query), body: undefined });
const items = (response: { body?: unknown } | undefined) => (response?.body as { items: { id: string; cai: string }[]; total: number }).items;
const code = (response: { body?: unknown } | undefined): string => ((response?.body as { type?: string } | undefined)?.type ?? "").split("/").pop() ?? "";

describe("the simulated continuity list", () => {
  it("answers one row per range in the order of the server: establishment, emission point, type and first number", () => {
    const response = get(build(), LIST);

    expect(response?.status).toBe(200);
    expect(items(response).map((row) => row.id)).toEqual([CONTINUITY_RANGE.calm, CONTINUITY_RANGE.credit, CONTINUITY_RANGE.defect, CONTINUITY_RANGE.closed]);
  });

  it("filters by type of document and by status in the server, and says how many match", () => {
    const model = build();

    expect(items(get(model, LIST, "documentType=credit_note")).map((row) => row.id)).toEqual([CONTINUITY_RANGE.credit]);
    expect(items(get(model, LIST, "status=suspended")).map((row) => row.id)).toEqual([CONTINUITY_RANGE.closed]);
    expect((get(model, LIST, "documentType=invoice&status=active")?.body as { total: number }).total).toBe(2);
    expect(items(get(model, LIST, "documentType=receipt"))).toEqual([]);
  });

  it("pages and orders in the server", () => {
    const model = build();

    const second = get(model, LIST, "page=1&size=2");
    expect((second?.body as { page: number; size: number; total: number }).total).toBe(4);
    expect(items(second).map((row) => row.id)).toEqual([CONTINUITY_RANGE.defect, CONTINUITY_RANGE.closed]);
    expect(items(get(model, LIST, "sort=rangeFrom,desc&size=1")).map((row) => row.id)).toHaveLength(1);
  });

  it("refuses a parameter that is out of range or a value that is not allowed (400 validation-failed)", () => {
    const model = build();

    for (const query of ["page=-1", "size=0", "size=201", "sort=cai,asc", "sort=rangeFrom,up", "documentType=x", "status=x"]) {
      expect(code(get(model, LIST, query)), query).toBe("validation-failed");
    }
  });

  it("has no ranges at all in the empty scenario", () => {
    expect(items(get(build({ continuity: "empty" }), LIST))).toEqual([]);
  });

  it("answers 403 on both routes when the account lacks the permissions", () => {
    const model = build({ continuity: "forbidden" });

    expect(code(get(model, LIST))).toBe("forbidden");
    expect(code(get(model, `${LIST}/${CONTINUITY_RANGE.calm}`))).toBe("forbidden");
  });

  it("fails the first reads with 500 and then recovers", () => {
    const model = build({ reads: "failing-first" });

    expect(get(model, LIST)?.status).toBe(500);
    expect(get(model, LIST)?.status).toBe(500);
    expect(get(model, LIST)?.status).toBe(500);
    expect(get(model, LIST)?.status).toBe(200);
  });

  it("writes nothing: a method other than GET is not one of its operations", () => {
    const model = build();

    expect(model.handle({ method: "POST", path: LIST, query: new URLSearchParams(), body: {} })).toBeUndefined();
    expect(model.handle({ method: "DELETE", path: `${LIST}/${CONTINUITY_RANGE.calm}`, query: new URLSearchParams(), body: undefined })).toBeUndefined();
  });
});

describe("the simulated continuity detail", () => {
  it("shows the calm range with its voided number backed by an approved decision, and the figures of the list", () => {
    const response = get(build(), `${LIST}/${CONTINUITY_RANGE.calm}`);

    const body = response?.body as { range: { unjustifiedGaps: number; hasIntegrityDefect: boolean }; gapIntervals: unknown[]; voidedNumbers: { items: { justified: boolean; decision?: { reasonCode: string } }[]; total: number } };
    expect(response?.status).toBe(200);
    expect(body.range.unjustifiedGaps).toBe(0);
    expect(body.range.hasIntegrityDefect).toBe(false);
    expect(body.gapIntervals).toEqual([]);
    expect(body.voidedNumbers.items).toHaveLength(1);
    expect(body.voidedNumbers.items[0]?.justified).toBe(true);
    expect(body.voidedNumbers.items[0]?.decision?.reasonCode).toBe("issued_in_error");
  });

  it("shows the range with an unjustified gap: its interval and a voided number with no decision", () => {
    const body = get(build(), `${LIST}/${CONTINUITY_RANGE.defect}`)?.body as {
      range: { unjustifiedGaps: number; hasIntegrityDefect: boolean };
      gapIntervals: { from: number; to: number; count: number }[];
      gapIntervalsTruncated: boolean;
      voidedNumbers: { items: { justified: boolean; decision?: unknown }[] };
    };

    expect(body.range.unjustifiedGaps).toBe(3);
    expect(body.range.hasIntegrityDefect).toBe(true);
    expect(body.gapIntervals).toEqual([{ from: 6, to: 7, count: 2 }]);
    expect(body.gapIntervalsTruncated).toBe(false);
    expect(body.voidedNumbers.items[0]?.justified).toBe(false);
    expect(body.voidedNumbers.items[0]?.decision).toBeUndefined();
  });

  it("pages and orders the voided numbers in the server", () => {
    const body = get(build(), `${LIST}/${CONTINUITY_RANGE.defect}`, "page=1&size=1&sort=sequenceNumber,desc")?.body as { voidedNumbers: { page: number; size: number; total: number; items: unknown[] } };

    expect(body.voidedNumbers.page).toBe(1);
    expect(body.voidedNumbers.size).toBe(1);
    expect(body.voidedNumbers.total).toBeGreaterThanOrEqual(2);
  });

  it("answers 404 for a range that does not exist and 400 for an id or a parameter that is not valid", () => {
    const model = build();

    expect(code(get(model, `${LIST}/00000000-0000-4000-8000-0000000c0999`))).toBe("resource-not-found");
    expect(code(get(model, `${LIST}/not-an-id`))).toBe("validation-failed");
    expect(code(get(model, `${LIST}/${CONTINUITY_RANGE.calm}`, "sort=issuedAt,asc"))).toBe("validation-failed");
    expect(code(get(model, `${LIST}/${CONTINUITY_RANGE.calm}`, "size=0"))).toBe("validation-failed");
  });

  it("does not disturb the CAI ranges the invoicing already answers", () => {
    const response = get(build(), `${INVOICING_BASE}/cai-ranges`);

    expect(response?.status).toBe(200);
    expect((response?.body as { total: number }).total).toBe(6);
  });
});
