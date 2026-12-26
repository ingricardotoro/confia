import { problem, type ContractResponse } from "../../src/test/contract-responses.ts";
import {
  rangeContinuity,
  rangeContinuityPage,
  sequenceContinuityDetail,
  voidedNumber,
  voidedWithoutDecision,
  type RangeContinuityBody,
  type VoidedNumberBody,
} from "../../src/shared/test-support/continuity-responses.ts";
import type { ModelResponse } from "./session-model.ts";

/**
 * The fiscal sequence continuity of the simulated API (invoicing-sequence-continuity cut): the two read routes of `/api/v1/invoicing/sequence-continuity`, over four fixed
 * ranges a journey needs. A thin simulation of the published shapes and of only what a journey needs: the figures are fixture values the simulator never derives (the real
 * counting is the backend's and is tested there), and paging, order and the two filters are done here as the server does them, never by the page. Every route is a read:
 * nothing is written and no `Idempotency-Key` is asked.
 */
export const SEQUENCE_CONTINUITY_BASE = "/api/v1/invoicing/sequence-continuity";
const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const DOCUMENT_TYPES: readonly string[] = ["invoice", "credit_note", "debit_note", "receipt"];
const STATUSES: readonly string[] = ["pending", "active", "exhausted", "expired", "suspended"];
const LIST_SORT_FIELDS = ["establishmentCode", "rangeFrom", "authorizedOn", "issuanceDeadline"] as const;
const DECIDER = "00000000-0000-4000-8000-0000000000a2";

/** The ids of the four ranges a journey names. */
export const CONTINUITY_RANGE = {
  /** An active range of invoices with no gap and one voided number backed by an approved decision: the calm state. */
  calm: "00000000-0000-4000-8000-0000000c0001",
  /** An active range of credit notes with no document yet. */
  credit: "00000000-0000-4000-8000-0000000c0002",
  /** An active range of invoices with two consumed numbers that have no document and a voided number with no approved decision: a severe integrity defect. */
  defect: "00000000-0000-4000-8000-0000000c0003",
  /** A suspended range of invoices that left numbers unused. */
  closed: "00000000-0000-4000-8000-0000000c0004",
} as const;

interface Interval {
  readonly from: number;
  readonly to: number;
  readonly count: number;
}

interface SeededRange {
  readonly range: RangeContinuityBody;
  readonly gapIntervals: readonly Interval[];
  readonly voidedNumbers: readonly VoidedNumberBody[];
}

const numberOf = (range: RangeContinuityBody, sequence: number): string => `${range.establishmentCode}-${range.emissionPointCode}-01-${String(sequence).padStart(8, "0")}`;

function seeded(): readonly SeededRange[] {
  const calm = rangeContinuity({ id: CONTINUITY_RANGE.calm });
  const credit = rangeContinuity({
    id: CONTINUITY_RANGE.credit,
    cai: "C1C2C3-C4C5C6-C7C8C9-C0C1C2-C3C4C5-C6",
    documentType: "credit_note",
    emissionPointCode: "003",
    rangeFrom: 1,
    rangeTo: 200,
    authorizedNumbers: 200,
    currentNumber: 0,
    issued: 0,
    inForce: 0,
    voided: 0,
    justifiedVoided: 0,
    availableNumbers: 200,
  });
  const defect = rangeContinuity({
    id: CONTINUITY_RANGE.defect,
    cai: "B1B2C3-B4B5B6-B7B8B9-B0B1B2-B3B4B5-B6",
    establishmentCode: "002",
    emissionPointCode: "001",
    rangeFrom: 1,
    rangeTo: 500,
    authorizedNumbers: 500,
    authorizedOn: "2026-10-15",
    issuanceDeadline: "2027-10-14",
    currentNumber: 12,
    issued: 10,
    inForce: 8,
    voided: 2,
    justifiedVoided: 1,
    voidedWithoutDecision: 1,
    missingNumbers: 2,
    unjustifiedGaps: 3,
    availableNumbers: 488,
    hasIntegrityDefect: true,
  });
  const closed = rangeContinuity({
    id: CONTINUITY_RANGE.closed,
    cai: "F1F2F3-F4F5F6-F7F8F9-F0F1F2-F3F4F5-F6",
    establishmentCode: "003",
    emissionPointCode: "001",
    rangeFrom: 1,
    rangeTo: 300,
    authorizedNumbers: 300,
    authorizedOn: "2026-03-01",
    issuanceDeadline: "2027-02-28",
    currentNumber: 120,
    issued: 120,
    inForce: 120,
    voided: 0,
    justifiedVoided: 0,
    availableNumbers: 0,
    unusedNumbers: 180,
    status: "suspended",
  });
  return [
    {
      range: calm,
      gapIntervals: [],
      voidedNumbers: [voidedNumber({ documentId: "00000000-0000-4000-8000-0000000d0001", sequenceNumber: 3, documentNumber: numberOf(calm, 3) })],
    },
    { range: credit, gapIntervals: [], voidedNumbers: [] },
    {
      range: defect,
      gapIntervals: [{ from: 6, to: 7, count: 2 }],
      voidedNumbers: [
        voidedWithoutDecision({ documentId: "00000000-0000-4000-8000-0000000d0002", sequenceNumber: 9, documentNumber: numberOf(defect, 9) }),
        voidedNumber({
          documentId: "00000000-0000-4000-8000-0000000d0003",
          sequenceNumber: 11,
          documentNumber: numberOf(defect, 11),
          decision: { decidedBy: DECIDER, decidedAt: "2026-11-21T16:00:00Z", reasonCode: "payment_registered_in_error" },
        }),
      ],
    },
    { range: closed, gapIntervals: [], voidedNumbers: [] },
  ];
}

export interface SequenceContinuityModel {
  /** The answer to a GET below `/api/v1/invoicing/sequence-continuity`, or `undefined` when the path is not one of its operations. */
  handle(path: string, query: URLSearchParams): ModelResponse | undefined;
}

const wrap = (response: ContractResponse): ModelResponse => ({ ...response, headers: {}, setCookies: [] });
const failure = (code: Parameters<typeof problem>[0], status: number): ModelResponse => wrap(problem(code, status));
const invalid = (field: string, reason = "invalid"): ModelResponse => wrap(problem("validation-failed", 400, { errors: [{ field, reason }] }));

interface Paging {
  readonly page: number;
  readonly size: number;
  readonly field: string;
  readonly direction: "asc" | "desc";
}

/** The paging and the order of a request, as the server reads them, or the answer that refuses them. */
function pagingOf(query: URLSearchParams, fields: readonly string[], defaultField: string): Paging | ModelResponse {
  const page = Number(query.get("page") ?? "0");
  const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
  if (!Number.isInteger(page) || page < 0) return invalid("page");
  if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) return invalid("size");
  const [field = defaultField, direction = "asc", ...rest] = (query.get("sort") ?? defaultField).split(",");
  if (!fields.includes(field) || (direction !== "asc" && direction !== "desc") || rest.length > 0) return invalid("sort");
  return { page, size, field, direction };
}

const isPaging = (value: Paging | ModelResponse): value is Paging => "field" in value;

/** `unreadable` answers 403 on both routes (the account lacks a permission); `readFailure` is the failing-first behavior the invoicing model owns. */
export function createSequenceContinuity(
  mode: "seeded" | "empty" | "forbidden",
  readFailure: () => ModelResponse | undefined,
): SequenceContinuityModel {
  const rows = mode === "seeded" ? seeded() : [];

  function list(query: URLSearchParams): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    const paging = pagingOf(query, LIST_SORT_FIELDS, "establishmentCode");
    if (!isPaging(paging)) return paging;
    const documentType = query.get("documentType");
    if (documentType !== null && documentType !== "" && !DOCUMENT_TYPES.includes(documentType)) return invalid("documentType", "pattern");
    const status = query.get("status");
    if (status !== null && status !== "" && !STATUSES.includes(status)) return invalid("status", "pattern");
    const matching = rows.filter(
      ({ range }) => (documentType === null || documentType === "" || range.documentType === documentType) && (status === null || status === "" || range.status === status),
    );
    const sign = paging.direction === "asc" ? 1 : -1;
    // The server's own order is the establishment, the emission point, the type and the first number; a chosen field breaks its ties by that order.
    const key = (range: RangeContinuityBody) => `${range.establishmentCode}|${range.emissionPointCode}|${range.documentType}|${String(range.rangeFrom).padStart(12, "0")}`;
    const value = (range: RangeContinuityBody): string =>
      paging.field === "rangeFrom"
        ? String(range.rangeFrom).padStart(12, "0")
        : paging.field === "authorizedOn"
          ? range.authorizedOn
          : paging.field === "issuanceDeadline"
            ? range.issuanceDeadline
            : "";
    const ordered = [...matching].sort((a, b) => {
      const left = `${value(a.range)}|${key(a.range)}`;
      const right = `${value(b.range)}|${key(b.range)}`;
      return left < right ? -sign : left > right ? sign : 0;
    });
    const items = ordered.slice(paging.page * paging.size, (paging.page + 1) * paging.size).map(({ range }) => range);
    return wrap(rangeContinuityPage(items, { page: paging.page, size: paging.size, total: ordered.length }));
  }

  function detail(id: string, query: URLSearchParams): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    if (!UUID.test(id)) return invalid("id");
    const paging = pagingOf(query, ["sequenceNumber"], "sequenceNumber");
    if (!isPaging(paging)) return paging;
    const found = rows.find(({ range }) => range.id === id);
    if (found === undefined) return failure("resource-not-found", 404);
    const sign = paging.direction === "asc" ? 1 : -1;
    const ordered = [...found.voidedNumbers].sort((a, b) => (a.sequenceNumber - b.sequenceNumber) * sign);
    const items = ordered.slice(paging.page * paging.size, (paging.page + 1) * paging.size);
    return wrap(
      sequenceContinuityDetail({
        range: found.range,
        gapIntervals: [...found.gapIntervals],
        gapIntervalsTruncated: false,
        voidedNumbers: { items, page: paging.page, size: paging.size, total: ordered.length },
      }),
    );
  }

  return {
    handle(path, query) {
      if (path !== SEQUENCE_CONTINUITY_BASE && !path.startsWith(`${SEQUENCE_CONTINUITY_BASE}/`)) return undefined;
      if (mode === "forbidden") return failure("forbidden", 403);
      if (path === SEQUENCE_CONTINUITY_BASE) return list(query);
      const id = decodeURIComponent(path.slice(SEQUENCE_CONTINUITY_BASE.length + 1));
      return id.includes("/") ? undefined : detail(id, query);
    },
  };
}
