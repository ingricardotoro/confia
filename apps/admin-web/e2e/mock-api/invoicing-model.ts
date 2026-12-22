import { createHash } from "node:crypto";
import { IssueInvoiceRequest, RegisterCaiRangeRequest, SuspendCaiRangeRequest } from "@confia/contracts/admin";
import { invoiceBody, invoicePage, invoiceRecord, invoiceSummary } from "../../src/shared/test-support/invoice-responses.ts";
import { caiRangePage, caiRangeRecord, problem, type ContractResponse } from "../../src/test/contract-responses.ts";
import {
  emptyCaiRanges,
  ME,
  NEW_RANGE_FIXTURE,
  seededCaiRanges,
  seededInvoices,
  type CaiRangeRow,
  type CaiStatus,
  type InvoiceLineRow,
  type InvoiceRow,
} from "./invoicing-seed.ts";
import type { InvoiceablePayment } from "./payments-model.ts";
import type { ModelResponse } from "./session-model.ts";

/**
 * The CAI ranges of the simulated API (invoicing-cai-ranges cut): the five operations of `/api/v1/invoicing/cai-ranges`, over rows kept in memory
 * for one scenario. A thin simulation of the published shapes and of only the rules a journey needs: a registration is born pending and refused when
 * its numbers overlap another range of the same establishment, emission point and document type whatever its status (409 `cai-range-overlap`); an
 * activation is decided in the order of the server (the state, the dual control, the deadline, the single active range) and the person who registered
 * the range is refused (403 `self-approval-forbidden`); a suspension takes a reason and leaves no way back. The figures the server computes from today
 * in Honduras (the percentage, the days remaining, the alert levels) are fixed fixture values of the rows: the simulator does no calendar maths and
 * the page never computes them. The real rules, and their limits, are tested in the backend. Paging, order and the status filter are done here as
 * the server does them; the page never does them. There is no `Idempotency-Key`, as in the backend: a repeat is refused by the state or the overlap.
 */
export const INVOICING_BASE = "/api/v1/invoicing";
/** How many reads fail first in the `failing-first` behavior: the first try and the two retries of the page. */
export const FAILING_READS = 3;
/** A fictitious trace id, the shape the backend gives. */
const TRACE_ID = "01J8Z4K2QF9P0X";
const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const SORT_FIELDS = ["issuanceDeadline", "authorizedOn", "createdAt"] as const;
const STATUSES: readonly string[] = ["pending", "active", "exhausted", "expired", "suspended"];
const REASON_MAX = 500;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** The days the server takes for an authorization or a deadline, as it judges them. */
const WINDOW_FROM = "2000-01-01";
const WINDOW_TO = "2100-12-31";

export interface InvoicingOptions {
  /** The ranges the scenario starts with. */
  readonly seed: "empty" | "seeded";
  /** The invoices the scenario starts with: none, or the one issued for the confirmed cash payment of the first scenario of the payments. */
  readonly invoices?: "none" | "issued";
  /** `exhausted`: the active range of invoices has no number left, so an issuance is refused (409 `cai-range-exhausted`). */
  readonly issuance?: "ok" | "exhausted";
  /** `forbidden`: a read answers, every write is refused with 403 and changes nothing. */
  readonly writes: "allowed" | "forbidden";
  /** `failing-first`: the first reads answer 500, then they recover. */
  readonly reads: "ok" | "failing-first";
}

export const DEFAULT_INVOICING: InvoicingOptions = { seed: "seeded", writes: "allowed", reads: "ok" };

export interface InvoicingRequest {
  readonly method: string;
  readonly path: string;
  readonly query: URLSearchParams;
  /** The parsed JSON body, or `undefined` when there was none or it was not JSON. */
  readonly body: unknown;
  readonly headers?: { readonly "idempotency-key": string | undefined };
}

/** What the simulated invoicing needs of the payments: a payment as it is, so an invoice can be issued for it. */
export interface InvoicingDependencies {
  readonly payments: { invoiceable(id: string): InvoiceablePayment | undefined };
}

export interface InvoicingModel {
  /** The answer to a request below `/api/v1/invoicing`, or `undefined` when the path is not one of its operations. */
  handle(request: InvoicingRequest): ModelResponse | undefined;
  /** What the scenario holds now, for a unit test; never the page. */
  ranges(): readonly CaiRangeRow[];
  /** The invoices of the scenario, in order of issue, for a unit test; never the page. */
  invoices(): readonly InvoiceRow[];
  /** Whether the payment has an issued invoice, which the simulated payments ask before they reverse one. */
  hasInvoice(paymentId: string): boolean;
}

const wrap = (response: ContractResponse): ModelResponse => ({ ...response, headers: {}, setCookies: [] });

const failure = (code: Parameters<typeof problem>[0], status: number, options: Parameters<typeof problem>[2] = {}): ModelResponse =>
  wrap(problem(code, status, options));

const invalid = (errors: { field: string; reason: string }[] = []): ModelResponse => failure("validation-failed", 400, { errors });

function schemaFailure(issues: readonly { path: PropertyKey[]; code: string }[]): ModelResponse {
  const errors = issues.map((issue) => ({
    field: issue.path.map(String).join(".") || "body",
    reason: issue.code === "invalid_format" ? "pattern" : "invalid",
  }));
  return invalid(errors);
}

/** The range as the server answers it: the numbers it holds and the consumption, the totals read from the numbers and the rest a fixed fixture. */
function bodyOf(row: CaiRangeRow) {
  const total = row.rangeTo - row.rangeFrom + 1;
  const consumed = row.currentNumber - row.rangeFrom + 1;
  return {
    id: row.id,
    cai: row.cai,
    documentType: row.documentType,
    establishmentCode: row.establishmentCode,
    emissionPointCode: row.emissionPointCode,
    rangeFrom: row.rangeFrom,
    rangeTo: row.rangeTo,
    currentNumber: row.currentNumber,
    authorizedOn: row.authorizedOn,
    issuanceDeadline: row.issuanceDeadline,
    status: row.status,
    registeredBy: row.registeredBy,
    activatedAt: row.activatedAt,
    activatedBy: row.activatedBy,
    suspendedAt: row.suspendedAt,
    suspendedBy: row.suspendedBy,
    suspensionReason: row.suspensionReason,
    consumption: {
      total,
      consumed,
      remaining: total - consumed,
      percentConsumed: row.fixture.percentConsumed,
      daysRemaining: row.fixture.daysRemaining,
      consumptionLevel: row.fixture.consumptionLevel,
      deadlineLevel: row.fixture.deadlineLevel,
      alertLevel: row.fixture.alertLevel,
    },
    createdAt: row.createdAt,
    updatedAt: row.updatedAt,
    version: row.version,
  };
}

const centsOf = (cents: number): { amount: string; currency: "HNL" } => ({
  amount: `${String(Math.floor(cents / 100))}.${String(cents % 100).padStart(2, "0")}`,
  currency: "HNL",
});

/** The invoice as the server answers it: the amounts read from the cents the simulator keeps, the totals the sums of the lines. */
function invoiceOf(row: InvoiceRow, ranges: readonly CaiRangeRow[]) {
  const sum = (pick: (line: InvoiceLineRow) => number): number => row.lines.reduce((total, line) => total + pick(line), 0);
  const range = ranges.find((candidate) => candidate.id === row.caiRangeId);
  return invoiceBody({
    id: row.id,
    number: `${row.establishmentCode}-${row.emissionPointCode}-01-${String(row.sequenceNumber).padStart(8, "0")}`,
    establishmentCode: row.establishmentCode,
    emissionPointCode: row.emissionPointCode,
    sequenceNumber: row.sequenceNumber,
    caiRangeId: row.caiRangeId,
    cai: row.cai,
    authorizedFrom: row.authorizedFrom,
    authorizedTo: row.authorizedTo,
    issuanceDeadline: range?.issuanceDeadline ?? row.issuanceDeadline,
    issuedAt: row.issuedAt,
    issuedBy: row.issuedBy,
    paymentId: row.paymentId,
    receiverName: row.receiverName,
    receiverHasRtn: row.receiverHasRtn,
    lines: row.lines.map((line, index) => ({
      chargeId: line.chargeId,
      lineNumber: index + 1,
      description: line.description,
      quantity: line.quantity,
      unitPrice: centsOf(line.unitCents),
      discountAmount: centsOf(line.discountCents),
      taxRatePercent: line.taxRatePercent,
      taxAmount: centsOf(line.taxCents),
      lineTotal: centsOf(line.totalCents),
    })),
    subtotal: centsOf(sum((line) => line.unitCents * line.quantity)),
    discountTotal: centsOf(sum((line) => line.discountCents)),
    taxTotal: centsOf(sum((line) => line.taxCents)),
    grandTotal: centsOf(sum((line) => line.totalCents)),
    contentHash: row.contentHash,
  });
}

const summaryOf = (row: InvoiceRow, ranges: readonly CaiRangeRow[]) => {
  const full = invoiceOf(row, ranges);
  return invoiceSummary({ id: full.id, number: full.number, issuedAt: full.issuedAt, paymentId: full.paymentId, receiverName: full.receiverName, grandTotal: full.grandTotal });
};

/** The hash of what the simulator issued: a stand-in for the provisional SHA-256 of the canonical content the server stores. */
const hashOf = (parts: readonly unknown[]): string => createHash("sha256").update(JSON.stringify(parts)).digest("hex");

export function createInvoicingModel(
  options: InvoicingOptions = DEFAULT_INVOICING,
  now: () => Date = () => new Date(),
  dependencies?: InvoicingDependencies,
): InvoicingModel {
  const rows = options.seed === "seeded" ? seededCaiRanges() : emptyCaiRanges();
  const invoices: InvoiceRow[] = options.invoices === "issued" ? seededInvoices() : [];
  const done = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  let reads = 0;
  let sequence = 100;

  function readFailure(): ModelResponse | undefined {
    if (options.reads !== "failing-first") return undefined;
    reads += 1;
    return reads <= FAILING_READS ? failure("internal-error", 500, { traceId: TRACE_ID }) : undefined;
  }

  /** Whether two ranges share a number of the same establishment, emission point and document type, whatever their status. */
  const overlaps = (a: CaiRangeRow, b: Pick<CaiRangeRow, "documentType" | "establishmentCode" | "emissionPointCode" | "rangeFrom" | "rangeTo">): boolean =>
    a.documentType === b.documentType &&
    a.establishmentCode === b.establishmentCode &&
    a.emissionPointCode === b.emissionPointCode &&
    a.rangeFrom <= b.rangeTo &&
    b.rangeFrom <= a.rangeTo;

  function list(query: URLSearchParams): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) return invalid([{ field: "page", reason: "invalid" }]);
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) return invalid([{ field: "size", reason: "invalid" }]);
    const [field = "", direction = "asc", ...rest] = (query.get("sort") ?? "issuanceDeadline,asc").split(",");
    if (!(SORT_FIELDS as readonly string[]).includes(field) || (direction !== "asc" && direction !== "desc") || rest.length > 0) {
      return invalid([{ field: "sort", reason: "invalid" }]);
    }
    const status = query.get("status");
    if (status !== null && status !== "" && !STATUSES.includes(status)) return invalid([{ field: "status", reason: "pattern" }]);
    const matching = rows.filter((row) => status === null || status === "" || row.status === status);
    const sign = direction === "asc" ? 1 : -1;
    // ISO dates and instants order as text, and the tie breaks on the id, so two requests see the same rows.
    const ordered = [...matching].sort((a, b) => {
      const left = a[field as (typeof SORT_FIELDS)[number]];
      const right = b[field as (typeof SORT_FIELDS)[number]];
      return left < right ? -sign : left > right ? sign : a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
    });
    return wrap(caiRangePage(ordered.slice(page * size, (page + 1) * size).map(bodyOf), { page, size, total: ordered.length }));
  }

  function detail(row: CaiRangeRow): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    return wrap(caiRangeRecord(bodyOf(row)));
  }

  function register(body: unknown): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    const parsed = RegisterCaiRangeRequest.safeParse(body);
    if (!parsed.success) return schemaFailure(parsed.error.issues);
    const input = parsed.data;
    // The domain refuses a last number before the first and a deadline that is not after the authorization, with no field named.
    if (input.rangeTo < input.rangeFrom || input.issuanceDeadline <= input.authorizedOn) return invalid();
    const outside = (day: string): boolean => day < WINDOW_FROM || day > WINDOW_TO;
    const days = [
      ...(outside(input.authorizedOn) ? [{ field: "authorizedOn", reason: "invalid" }] : []),
      ...(outside(input.issuanceDeadline) ? [{ field: "issuanceDeadline", reason: "invalid" }] : []),
    ];
    if (days.length > 0) return invalid(days);
    if (rows.some((row) => overlaps(row, input))) return failure("cai-range-overlap", 409);
    sequence += 1;
    const stamp = now().toISOString();
    const row: CaiRangeRow = {
      id: `00000000-0000-4000-8000-0000000b${String(sequence).padStart(4, "0")}`,
      cai: input.cai,
      documentType: input.documentType,
      establishmentCode: input.establishmentCode,
      emissionPointCode: input.emissionPointCode,
      rangeFrom: input.rangeFrom,
      rangeTo: input.rangeTo,
      currentNumber: input.rangeFrom - 1,
      authorizedOn: input.authorizedOn,
      issuanceDeadline: input.issuanceDeadline,
      status: "pending",
      registeredBy: ME,
      activatedAt: null,
      activatedBy: null,
      suspendedAt: null,
      suspendedBy: null,
      suspensionReason: null,
      createdAt: stamp,
      updatedAt: stamp,
      version: 0,
      fixture: NEW_RANGE_FIXTURE,
    };
    rows.push(row);
    return wrap(caiRangeRecord(bodyOf(row), 201));
  }

  /** The order of the server: the state, the dual control, the deadline and the single active range. */
  function activate(row: CaiRangeRow): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    // A range that shows `expired` and was never activated is a pending one past its deadline: it passes the state check and is refused by the
    // deadline. One that was activated is stored active, and the state refuses it.
    const wasPending: readonly CaiStatus[] = ["pending", "expired"];
    if (!wasPending.includes(row.status) || row.activatedBy !== null) return failure("invalid-cai-range-state", 409);
    if (row.registeredBy === ME) return failure("self-approval-forbidden", 403);
    if (row.status === "expired") return failure("cai-range-expired", 409);
    const sameCombination = (other: CaiRangeRow): boolean =>
      other.documentType === row.documentType && other.establishmentCode === row.establishmentCode && other.emissionPointCode === row.emissionPointCode;
    if (rows.some((other) => other !== row && other.status === "active" && sameCombination(other))) return failure("cai-range-active-exists", 409);
    const stamp = now().toISOString();
    Object.assign(row, { status: "active", activatedAt: stamp, activatedBy: ME, updatedAt: stamp, version: row.version + 1 });
    return wrap(caiRangeRecord(bodyOf(row)));
  }

  function suspend(row: CaiRangeRow, body: unknown): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    const parsed = SuspendCaiRangeRequest.safeParse(body);
    if (!parsed.success) return schemaFailure(parsed.error.issues);
    const { reason } = parsed.data;
    if (reason.trim() === "") return invalid([{ field: "reason", reason: "required" }]);
    if (Array.from(reason).length > REASON_MAX) return invalid([{ field: "reason", reason: "size" }]);
    // The server refuses control and format characters in the reason (the pattern `^[^\p{Cc}\p{Cf}]*$`).
    if (/[\p{Cc}\p{Cf}]/u.test(reason)) return invalid([{ field: "reason", reason: "pattern" }]);
    if (row.status !== "pending" && row.status !== "active") return failure("invalid-cai-range-state", 409);
    const stamp = now().toISOString();
    Object.assign(row, { status: "suspended", suspendedAt: stamp, suspendedBy: ME, suspensionReason: reason, updatedAt: stamp, version: row.version + 1 });
    return wrap(caiRangeRecord(bodyOf(row)));
  }

  function listInvoices(query: URLSearchParams): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) return invalid([{ field: "page", reason: "invalid" }]);
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) return invalid([{ field: "size", reason: "invalid" }]);
    const paymentId = query.get("paymentId");
    if (paymentId !== null && paymentId !== "" && !UUID.test(paymentId)) return invalid([{ field: "paymentId", reason: "invalid" }]);
    const matching = invoices.filter((row) => paymentId === null || paymentId === "" || row.paymentId === paymentId);
    // Newest issued first, the order of the server when none is asked.
    const ordered = [...matching].sort((a, b) => (a.issuedAt < b.issuedAt ? 1 : a.issuedAt > b.issuedAt ? -1 : a.id < b.id ? 1 : -1));
    return wrap(invoicePage(ordered.slice(page * size, (page + 1) * size).map((row) => summaryOf(row, rows)), { page, size, total: ordered.length }));
  }

  function invoiceDetail(id: string): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    if (!UUID.test(id)) return invalid([{ field: "id", reason: "invalid" }]);
    const found = invoices.find((row) => row.id === id);
    return found === undefined ? failure("resource-not-found", 404) : wrap(invoiceRecord(invoiceOf(found, rows)));
  }

  function issue(body: unknown, key: string | undefined): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const parsed = IssueInvoiceRequest.safeParse(body);
    if (!parsed.success) return schemaFailure(parsed.error.issues);
    const input = parsed.data;
    const fingerprint = JSON.stringify([ME, input.paymentId, input.establishmentCode, input.emissionPointCode]);
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);
    const payment = dependencies?.payments.invoiceable(input.paymentId);
    if (payment === undefined) return failure("resource-not-found", 404);
    if (payment.status !== "confirmed") return failure("payment-not-invoiceable", 409);
    if (invoices.some((row) => row.paymentId === payment.id)) return failure("payment-already-invoiced", 409);
    const range = rows.find(
      (row) => row.status === "active" && row.documentType === "invoice" && row.establishmentCode === input.establishmentCode && row.emissionPointCode === input.emissionPointCode,
    );
    if (range === undefined) return failure("no-active-cai-range", 409);
    if (options.issuance === "exhausted" || range.currentNumber >= range.rangeTo) return failure("cai-range-exhausted", 409);
    if (payment.allocations.length === 0) return failure("payment-nothing-to-invoice", 422);

    const stamp = now().toISOString();
    range.currentNumber += 1;
    range.updatedAt = stamp;
    range.version += 1;
    if (range.currentNumber === range.rangeTo) range.status = "exhausted";
    const lines: InvoiceLineRow[] = payment.allocations.map((allocation) => ({
      chargeId: allocation.chargeId,
      description: `${allocation.conceptName} ${allocation.periodLabel}`,
      quantity: 1,
      unitCents: allocation.cents,
      discountCents: 0,
      taxRatePercent: null,
      taxCents: 0,
      totalCents: allocation.cents,
    }));
    sequence += 1;
    const row: InvoiceRow = {
      id: `00000000-0000-4000-8000-0000000e${String(sequence).padStart(4, "0")}`,
      paymentId: payment.id,
      caiRangeId: range.id,
      cai: range.cai,
      establishmentCode: range.establishmentCode,
      emissionPointCode: range.emissionPointCode,
      sequenceNumber: range.currentNumber,
      authorizedFrom: range.rangeFrom,
      authorizedTo: range.rangeTo,
      issuanceDeadline: range.issuanceDeadline,
      issuedAt: stamp,
      issuedBy: ME,
      receiverName: "Rosa Elena Ejemplo Discua",
      receiverHasRtn: false,
      lines,
      contentHash: hashOf([range.cai, range.currentNumber, payment.id, lines]),
    };
    invoices.push(row);
    const response = invoiceRecord(invoiceOf(row, rows), 201);
    done.set(key, { fingerprint, response });
    return wrap(response);
  }

  return {
    ranges: () => rows,
    invoices: () => invoices,
    hasInvoice: (paymentId) => invoices.some((row) => row.paymentId === paymentId),
    handle({ method, path, query, body, headers }) {
      if (path === `${INVOICING_BASE}/invoices`) {
        if (method === "GET") return listInvoices(query);
        return method === "POST" ? issue(body, headers?.["idempotency-key"]) : undefined;
      }
      const invoiceMatch = /^\/api\/v1\/invoicing\/invoices\/([^/]+)$/.exec(path);
      if (invoiceMatch !== null) return method === "GET" ? invoiceDetail(decodeURIComponent(invoiceMatch[1] ?? "")) : undefined;
      if (path === `${INVOICING_BASE}/cai-ranges`) {
        if (method === "GET") return list(query);
        return method === "POST" ? register(body) : undefined;
      }
      const match = /^\/api\/v1\/invoicing\/cai-ranges\/([^/]+)(?:\/(activation|suspension))?$/.exec(path);
      if (match === null) return undefined;
      const [, id = "", action] = match;
      if (!UUID.test(id)) return invalid([{ field: "id", reason: "invalid" }]);
      const found = rows.find((row) => row.id === id);
      if (action === undefined) {
        if (method !== "GET") return undefined;
        return found === undefined ? failure("resource-not-found", 404) : detail(found);
      }
      if (method !== "POST") return undefined;
      if (options.writes === "forbidden") return failure("forbidden", 403);
      if (found === undefined) return failure("resource-not-found", 404);
      return action === "activation" ? activate(found) : suspend(found, body);
    },
  };
}
