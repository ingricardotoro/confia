import { createHash } from "node:crypto";
import { IssueCreditNoteRequest, IssueInvoiceRequest, RegisterCaiRangeRequest, RequestInvoiceVoidRequest, SuspendCaiRangeRequest } from "@confia/contracts/admin";
import {
  creditNoteBody,
  creditNoteRecord,
  invoiceBody,
  invoicePage,
  invoiceRecord,
  invoiceSummary,
  invoiceVoidPage,
  invoiceVoidRecord,
  invoiceVoidRequestBody,
} from "../../src/shared/test-support/invoice-responses.ts";
import { caiRangePage, caiRangeRecord, problem, type ContractResponse } from "../../src/test/contract-responses.ts";
import {
  emptyCaiRanges,
  ME,
  NEW_RANGE_FIXTURE,
  OTHER,
  seededCaiRanges,
  seededInvoices,
  type CaiRangeRow,
  type CaiStatus,
  type InvoiceLineRow,
  type InvoiceRow,
} from "./invoicing-seed.ts";
import type { InvoiceablePayment } from "./payments-model.ts";
import { createSequenceContinuity } from "./sequence-continuity-model.ts";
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
  /**
   * The invoices the scenario starts with: none, the one issued for the confirmed cash payment of the first scenario of the payments by the signed in account, or
   * the same one issued by another account (so the signed in account may credit it: the issuer of an invoice cannot).
   */
  readonly invoices?: "none" | "issued" | "issued-by-other";
  /** `no-range`: the institution has no active range of credit notes, so a credit note is refused (409 `no-active-cai-range`). */
  readonly creditNotes?: "ok" | "no-range";
  /** `pending-by-other`: the first invoice already has a request to void it, made by ANOTHER account, so the signed in one may decide it (the invoice needs `invoices`). */
  readonly voidRequests?: "none" | "pending-by-other";
  /** `window-closed`: the Honduras day of the issuance has passed, so a request and an approval are refused (409 `invoice-void-window-closed`). */
  readonly voids?: "ok" | "window-closed";
  /** `exhausted`: the active range of invoices has no number left, so an issuance is refused (409 `cai-range-exhausted`). */
  readonly issuance?: "ok" | "exhausted";
  /**
   * The fiscal sequence continuity (a read only report, in `sequence-continuity-model.ts`): four ranges (the default), none at all, or `forbidden`, where the account lacks
   * the permissions the server asks and both routes answer 403.
   */
  readonly continuity?: "seeded" | "empty" | "forbidden";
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
  /** The credit notes of the scenario, in order of issue, for a unit test; never the page. */
  creditNotes(): readonly CreditNoteRow[];
  /** The requests to void an invoice, in order of request, for a unit test; never the page. */
  voidRequests(): readonly VoidRequestRow[];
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

/** What the simulator says of the void of one invoice: whether it is voided, and the latest request as the server answers it. */
interface VoidState {
  readonly voided: boolean;
  readonly latest?: ReturnType<typeof invoiceVoidRequestBody> | undefined;
}
const NOT_VOIDED: VoidState = { voided: false };

/** What a request to void an invoice keeps in the simulator; its state is derived from its decision and the clock, as the server derives it. */
export interface VoidRequestRow {
  readonly id: string;
  readonly invoiceId: string;
  readonly reason: string;
  readonly reasonText: string;
  readonly requestedBy: string;
  readonly requestedAt: string;
  decision?: { readonly outcome: "APPROVED" | "REJECTED"; readonly decidedBy: string; readonly decidedAt: string };
}

/** A request is decided within 72 hours of being made. */
const VOID_WINDOW_MS = 72 * 60 * 60 * 1000;
const VOID_STATUSES: readonly string[] = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"];

const centsOf = (cents: number): { amount: string; currency: "HNL" } => ({
  amount: `${String(Math.floor(cents / 100))}.${String(cents % 100).padStart(2, "0")}`,
  currency: "HNL",
});

/** The invoice as the server answers it: the amounts read from the cents the simulator keeps, the totals the sums of the lines. */
function invoiceOf(row: InvoiceRow, ranges: readonly CaiRangeRow[], notes: readonly CreditNoteRow[] = [], voidState: VoidState = NOT_VOIDED) {
  const sum = (pick: (line: InvoiceLineRow) => number): number => row.lines.reduce((total, line) => total + pick(line), 0);
  const range = ranges.find((candidate) => candidate.id === row.caiRangeId);
  const mine = notes.filter((note) => note.invoiceId === row.id);
  const creditedOf = (lineNumber: number): number =>
    mine.reduce((total, note) => total + note.lines.filter((line) => line.originalLineNumber === lineNumber).reduce((sub, line) => sub + line.totalCents, 0), 0);
  return invoiceBody({
    id: row.id,
    status: voidState.voided ? "voided" : mine.length > 0 ? "credited" : "issued",
    ...(voidState.latest === undefined ? {} : { voidRequest: voidState.latest }),
    creditNotes: mine.map((note) => ({
      id: note.id,
      number: creditNoteNumberOf(note),
      issuedAt: note.issuedAt,
      reason: note.reason as "other",
      grandTotal: centsOf(note.lines.reduce((total, line) => total + line.totalCents, 0)),
    })),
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
      uncreditedTotal: centsOf(line.totalCents - creditedOf(index + 1)),
    })),
    subtotal: centsOf(sum((line) => line.unitCents * line.quantity)),
    discountTotal: centsOf(sum((line) => line.discountCents)),
    taxTotal: centsOf(sum((line) => line.taxCents)),
    grandTotal: centsOf(sum((line) => line.totalCents)),
    contentHash: row.contentHash,
  });
}

const creditNoteNumberOf = (note: Pick<CreditNoteRow, "sequenceNumber">): string => `001-002-03-${String(note.sequenceNumber).padStart(8, "0")}`;

/** The credit note as the server answers it: the amounts read from the cents the simulator keeps, the totals the sums of the lines. */
function creditNoteOf(note: CreditNoteRow, invoice: InvoiceRow) {
  const total = note.lines.reduce((sum, line) => sum + line.totalCents, 0);
  const tax = note.lines.reduce((sum, line) => sum + line.taxCents, 0);
  return creditNoteBody({
    id: note.id,
    number: creditNoteNumberOf(note),
    sequenceNumber: note.sequenceNumber,
    cai: CREDIT_RANGE.cai,
    authorizedFrom: CREDIT_RANGE.from,
    authorizedTo: CREDIT_RANGE.to,
    issuanceDeadline: CREDIT_RANGE.deadline,
    issuedAt: note.issuedAt,
    issuedBy: ME,
    originalInvoiceId: invoice.id,
    originalInvoiceNumber: `${invoice.establishmentCode}-${invoice.emissionPointCode}-01-${String(invoice.sequenceNumber).padStart(8, "0")}`,
    paymentId: invoice.paymentId,
    reason: note.reason as "other",
    reasonText: note.reasonText,
    receiverName: invoice.receiverName,
    receiverHasRtn: invoice.receiverHasRtn,
    lines: note.lines.map((line, index) => {
      const original = invoice.lines[line.originalLineNumber - 1];
      return {
        lineNumber: index + 1,
        originalLineNumber: line.originalLineNumber,
        chargeId: original?.chargeId ?? invoice.id,
        description: original?.description ?? "",
        quantity: 1,
        unitPrice: centsOf(line.totalCents - line.taxCents),
        discountAmount: centsOf(0),
        taxRatePercent: original?.taxRatePercent ?? null,
        taxAmount: centsOf(line.taxCents),
        lineTotal: centsOf(line.totalCents),
      };
    }),
    subtotal: centsOf(total - tax),
    discountTotal: centsOf(0),
    taxTotal: centsOf(tax),
    grandTotal: centsOf(total),
    contentHash: note.contentHash,
  });
}

const summaryOf = (row: InvoiceRow, ranges: readonly CaiRangeRow[], voidState: VoidState = NOT_VOIDED) => {
  const full = invoiceOf(row, ranges, [], voidState);
  return invoiceSummary({ id: full.id, number: full.number, status: full.status, issuedAt: full.issuedAt, paymentId: full.paymentId, receiverName: full.receiverName, grandTotal: full.grandTotal });
};

const invoiceNumberOf = (row: InvoiceRow): string => `${row.establishmentCode}-${row.emissionPointCode}-01-${String(row.sequenceNumber).padStart(8, "0")}`;

/** What a credit note keeps in the simulator: the invoice, the reason and the credited lines, in integer cents. */
export interface CreditNoteRow {
  readonly id: string;
  readonly invoiceId: string;
  readonly sequenceNumber: number;
  readonly issuedAt: string;
  readonly reason: string;
  readonly reasonText: string | null;
  readonly lines: readonly { readonly originalLineNumber: number; readonly totalCents: number; readonly taxCents: number }[];
  readonly contentHash: string;
}

/** The cents of an amount typed as text (`100`, `100.5`, `100.50`), by its digits. The simulator is the server: it may add; the page never does. */
const centsOfText = (text: string): number => {
  const [whole = "0", fraction = ""] = text.split(".");
  return Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
};

/** The credit note range of the simulated institution: an active one of establishment 001 and emission point 002, which no list of ranges shows. */
const CREDIT_RANGE = { cai: "C3D4E5-F6A7B8", from: 1, to: 500, deadline: "2027-03-31" } as const;

/** The hash of what the simulator issued: a stand-in for the provisional SHA-256 of the canonical content the server stores. */
const hashOf = (parts: readonly unknown[]): string => createHash("sha256").update(JSON.stringify(parts)).digest("hex");

export function createInvoicingModel(
  options: InvoicingOptions = DEFAULT_INVOICING,
  now: () => Date = () => new Date(),
  dependencies?: InvoicingDependencies,
): InvoicingModel {
  const rows = options.seed === "seeded" ? seededCaiRanges() : emptyCaiRanges();
  const invoices: InvoiceRow[] = options.invoices === "issued" ? seededInvoices() : options.invoices === "issued-by-other" ? seededInvoices(OTHER) : [];
  const creditNotes: CreditNoteRow[] = [];
  const voidRequests: VoidRequestRow[] =
    options.voidRequests === "pending-by-other" && invoices[0] !== undefined
      ? [
          {
            id: "00000000-0000-4000-8000-0000000a0001",
            invoiceId: invoices[0].id,
            reason: "issued_in_error",
            reasonText: "La factura se emitió con el receptor equivocado",
            requestedBy: OTHER,
            requestedAt: new Date(now().getTime() - 60 * 60 * 1000).toISOString(),
          },
        ]
      : [];
  const voidedInvoices = new Set<string>();
  const voidDone = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  const creditDone = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  const done = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  let reads = 0;
  let sequence = 100;

  function readFailure(): ModelResponse | undefined {
    if (options.reads !== "failing-first") return undefined;
    reads += 1;
    return reads <= FAILING_READS ? failure("internal-error", 500, { traceId: TRACE_ID }) : undefined;
  }

  const continuity = createSequenceContinuity(options.continuity ?? "seeded", readFailure);

  const voidStatusOf = (row: VoidRequestRow): "PENDING" | "APPROVED" | "REJECTED" | "EXPIRED" =>
    row.decision !== undefined ? row.decision.outcome : now().getTime() > Date.parse(row.requestedAt) + VOID_WINDOW_MS ? "EXPIRED" : "PENDING";

  /** The request as the server answers it, with the invoice it is about. */
  function voidBodyOf(row: VoidRequestRow, invoice: InvoiceRow) {
    return invoiceVoidRequestBody({
      id: row.id,
      invoiceId: invoice.id,
      invoiceNumber: invoiceNumberOf(invoice),
      paymentId: invoice.paymentId,
      issuedBy: invoice.issuedBy,
      reason: row.reason as "other",
      reasonText: row.reasonText,
      requestedBy: row.requestedBy,
      requestedAt: row.requestedAt,
      expiresAt: new Date(Date.parse(row.requestedAt) + VOID_WINDOW_MS).toISOString(),
      status: voidStatusOf(row),
      ...(row.decision === undefined ? {} : { decision: { outcome: row.decision.outcome, decidedBy: row.decision.decidedBy, decidedAt: row.decision.decidedAt } }),
    });
  }

  /** The latest request of an invoice, decided or not, and whether the invoice is voided. */
  function voidStateOf(invoice: InvoiceRow): VoidState {
    const latest = voidRequests.filter((row) => row.invoiceId === invoice.id).at(-1);
    return { voided: voidedInvoices.has(invoice.id), latest: latest === undefined ? undefined : voidBodyOf(latest, invoice) };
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
    return wrap(invoicePage(ordered.slice(page * size, (page + 1) * size).map((row) => summaryOf(row, rows, voidStateOf(row))), { page, size, total: ordered.length }));
  }

  function invoiceDetail(id: string): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    if (!UUID.test(id)) return invalid([{ field: "id", reason: "invalid" }]);
    const found = invoices.find((row) => row.id === id);
    return found === undefined ? failure("resource-not-found", 404) : wrap(invoiceRecord(invoiceOf(found, rows, creditNotes, voidStateOf(found))));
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
    // A voided invoice no longer holds the payment: the payment can be invoiced again.
    if (invoices.some((row) => row.paymentId === payment.id && !voidedInvoices.has(row.id))) return failure("payment-already-invoiced", 409);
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
    const response = invoiceRecord(invoiceOf(row, rows, creditNotes, voidStateOf(row)), 201);
    done.set(key, { fingerprint, response });
    return wrap(response);
  }

  function creditNoteDetail(id: string): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    if (!UUID.test(id)) return invalid([{ field: "id", reason: "invalid" }]);
    const found = creditNotes.find((note) => note.id === id);
    const invoice = found === undefined ? undefined : invoices.find((row) => row.id === found.invoiceId);
    return found === undefined || invoice === undefined ? failure("resource-not-found", 404) : wrap(creditNoteRecord(creditNoteOf(found, invoice)));
  }

  /** The order of the server: the key, the request, the invoice, the issuer, the reason, each line against what is left of it, then the range. */
  function issueCreditNoteOf(invoiceIdText: string, body: unknown, key: string | undefined): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const parsed = IssueCreditNoteRequest.safeParse(body);
    if (!parsed.success) return schemaFailure(parsed.error.issues);
    const input = parsed.data;
    const fingerprint = JSON.stringify([ME, invoiceIdText, input]);
    const previous = creditDone.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);
    const invoice = UUID.test(invoiceIdText) ? invoices.find((row) => row.id === invoiceIdText) : undefined;
    if (invoice === undefined) return failure("resource-not-found", 404);
    if (invoice.issuedBy === ME) return failure("credit-note-same-actor", 403);
    const reasonText = input.reasonText?.trim() ?? "";
    if (input.reason === "other" && reasonText === "") return failure("credit-note-reason-required", 422);
    const seen = new Set<number>();
    const lines: CreditNoteRow["lines"][number][] = [];
    for (const requested of input.lines) {
      const original = invoice.lines[requested.lineNumber - 1];
      if (original === undefined || seen.has(requested.lineNumber)) return failure("invalid-fiscal-document", 422);
      seen.add(requested.lineNumber);
      const cents = centsOfText(requested.amount.amount);
      const left =
        original.totalCents -
        creditNotes
          .filter((note) => note.invoiceId === invoice.id)
          .reduce((total, note) => total + note.lines.filter((line) => line.originalLineNumber === requested.lineNumber).reduce((sub, line) => sub + line.totalCents, 0), 0);
      if (cents <= 0 || cents > left) return failure("credit-note-exceeds-uncredited", 422);
      lines.push({ originalLineNumber: requested.lineNumber, totalCents: cents, taxCents: Math.round((cents * original.taxCents) / original.totalCents) });
    }
    if (options.creditNotes === "no-range") return failure("no-active-cai-range", 409);
    sequence += 1;
    const note: CreditNoteRow = {
      id: `00000000-0000-4000-8000-0000000f${String(sequence).padStart(4, "0")}`,
      invoiceId: invoice.id,
      sequenceNumber: creditNotes.length + 1,
      issuedAt: now().toISOString(),
      reason: input.reason,
      reasonText: reasonText === "" ? null : reasonText,
      lines,
      contentHash: hashOf(["credit-note", invoice.id, creditNotes.length + 1, lines]),
    };
    creditNotes.push(note);
    const response = creditNoteRecord(creditNoteOf(note, invoice), 201);
    creditDone.set(key, { fingerprint, response });
    return wrap(response);
  }

  const invoiceHasNotes = (invoice: InvoiceRow): boolean => creditNotes.some((note) => note.invoiceId === invoice.id);

  /** The order of the server: the key, the request, the invoice, then the state of the invoice (voided, credit notes, the day) and last the request waiting. */
  function requestVoidOf(invoiceIdText: string, body: unknown, key: string | undefined): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const parsed = RequestInvoiceVoidRequest.safeParse(body);
    if (!parsed.success) return schemaFailure(parsed.error.issues);
    const input = parsed.data;
    const fingerprint = JSON.stringify([ME, invoiceIdText, input]);
    const previous = voidDone.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);
    const invoice = UUID.test(invoiceIdText) ? invoices.find((row) => row.id === invoiceIdText) : undefined;
    if (invoice === undefined) return failure("resource-not-found", 404);
    const text = input.reasonText.trim();
    if (Array.from(text).length < 20 || Array.from(text).length > REASON_MAX || /[\p{Cc}\p{Cf}]/u.test(text)) return failure("invoice-void-reason-invalid", 422);
    if (voidedInvoices.has(invoice.id)) return failure("fiscal-document-already-voided", 409);
    if (invoiceHasNotes(invoice)) return failure("invoice-has-credit-notes", 409);
    if (options.voids === "window-closed") return failure("invoice-void-window-closed", 409);
    if (voidRequests.some((row) => row.invoiceId === invoice.id && voidStatusOf(row) === "PENDING")) return failure("invoice-void-request-pending", 409);
    const row: VoidRequestRow = {
      id: `00000000-0000-4000-8000-0000000a${String(voidRequests.length + 1).padStart(4, "0")}`,
      invoiceId: invoice.id,
      reason: input.reason,
      reasonText: text,
      requestedBy: ME,
      requestedAt: now().toISOString(),
    };
    voidRequests.push(row);
    const response = invoiceVoidRecord(voidBodyOf(row, invoice), 201);
    voidDone.set(key, { fingerprint, response });
    return wrap(response);
  }

  /** The order of the server: the key, the request, whether it was decided, whether it expired, the issuer, the requester, and for an approval the invoice and the day. */
  function decideVoidOf(row: VoidRequestRow | undefined, approves: boolean, key: string | undefined): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const fingerprint = JSON.stringify([ME, approves ? "approval" : "rejection", row?.id]);
    const previous = voidDone.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);
    const invoice = row === undefined ? undefined : invoices.find((candidate) => candidate.id === row.invoiceId);
    if (row === undefined || invoice === undefined) return failure("resource-not-found", 404);
    const status = voidStatusOf(row);
    if (status === "APPROVED" || status === "REJECTED") return failure("invoice-void-request-already-decided", 409);
    if (status === "EXPIRED") return failure("invoice-void-request-expired", 409);
    if (invoice.issuedBy === ME) return failure("invoice-void-issuer-cannot-decide", 403);
    if (row.requestedBy === ME) return failure("invoice-void-requester-cannot-decide", 403);
    if (approves) {
      if (voidedInvoices.has(invoice.id)) return failure("fiscal-document-already-voided", 409);
      if (invoiceHasNotes(invoice)) return failure("invoice-has-credit-notes", 409);
      if (options.voids === "window-closed") return failure("invoice-void-window-closed", 409);
      voidedInvoices.add(invoice.id);
    }
    row.decision = { outcome: approves ? "APPROVED" : "REJECTED", decidedBy: ME, decidedAt: now().toISOString() };
    const response = invoiceVoidRecord(voidBodyOf(row, invoice));
    voidDone.set(key, { fingerprint, response });
    return wrap(response);
  }

  function listVoids(query: URLSearchParams): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) return invalid([{ field: "page", reason: "invalid" }]);
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) return invalid([{ field: "size", reason: "invalid" }]);
    const [field = "requestedAt", direction = "desc", ...rest] = (query.get("sort") ?? "requestedAt,desc").split(",");
    if (field !== "requestedAt" || (direction !== "asc" && direction !== "desc") || rest.length > 0) return invalid([{ field: "sort", reason: "invalid" }]);
    const status = query.get("status");
    if (status !== null && status !== "" && !VOID_STATUSES.includes(status)) return invalid([{ field: "status", reason: "pattern" }]);
    const invoiceIdFilter = query.get("invoiceId");
    if (invoiceIdFilter !== null && invoiceIdFilter !== "" && !UUID.test(invoiceIdFilter)) return invalid([{ field: "invoiceId", reason: "invalid" }]);
    const matching = voidRequests.filter(
      (row) => (status === null || status === "" || voidStatusOf(row) === status) && (invoiceIdFilter === null || invoiceIdFilter === "" || row.invoiceId === invoiceIdFilter),
    );
    const sign = direction === "asc" ? 1 : -1;
    const ordered = [...matching].sort((a, b) => (a.requestedAt < b.requestedAt ? -sign : a.requestedAt > b.requestedAt ? sign : a.id < b.id ? -1 : 1));
    const items = ordered.slice(page * size, (page + 1) * size).flatMap((row) => {
      const invoice = invoices.find((candidate) => candidate.id === row.invoiceId);
      return invoice === undefined ? [] : [voidBodyOf(row, invoice)];
    });
    return wrap(invoiceVoidPage(items, { page, size, total: ordered.length }));
  }

  function voidDetail(id: string): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    if (!UUID.test(id)) return invalid([{ field: "id", reason: "invalid" }]);
    const found = voidRequests.find((row) => row.id === id);
    const invoice = found === undefined ? undefined : invoices.find((row) => row.id === found.invoiceId);
    return found === undefined || invoice === undefined ? failure("resource-not-found", 404) : wrap(invoiceVoidRecord(voidBodyOf(found, invoice)));
  }

  return {
    ranges: () => rows,
    invoices: () => invoices,
    creditNotes: () => creditNotes,
    voidRequests: () => voidRequests,
    // A voided invoice no longer holds its payment, so the payment may be reversed.
    hasInvoice: (paymentId) => invoices.some((row) => row.paymentId === paymentId && !voidedInvoices.has(row.id)),
    handle({ method, path, query, body, headers }) {
      if (method === "GET") {
        const report = continuity.handle(path, query);
        if (report !== undefined) return report;
      }
      if (path === `${INVOICING_BASE}/invoices`) {
        if (method === "GET") return listInvoices(query);
        return method === "POST" ? issue(body, headers?.["idempotency-key"]) : undefined;
      }
      const voidRequest = /^\/api\/v1\/invoicing\/invoices\/([^/]+)\/void-requests$/.exec(path);
      if (voidRequest !== null) return method === "POST" ? requestVoidOf(decodeURIComponent(voidRequest[1] ?? ""), body, headers?.["idempotency-key"]) : undefined;
      if (path === `${INVOICING_BASE}/void-requests`) return method === "GET" ? listVoids(query) : undefined;
      const voidDecision = /^\/api\/v1\/invoicing\/void-requests\/([^/]+)\/(approval|rejection)$/.exec(path);
      if (voidDecision !== null) {
        if (method !== "POST") return undefined;
        const id = decodeURIComponent(voidDecision[1] ?? "");
        return decideVoidOf(UUID.test(id) ? voidRequests.find((row) => row.id === id) : undefined, voidDecision[2] === "approval", headers?.["idempotency-key"]);
      }
      const voidMatch = /^\/api\/v1\/invoicing\/void-requests\/([^/]+)$/.exec(path);
      if (voidMatch !== null) return method === "GET" ? voidDetail(decodeURIComponent(voidMatch[1] ?? "")) : undefined;
      const noteIssue = /^\/api\/v1\/invoicing\/invoices\/([^/]+)\/credit-notes$/.exec(path);
      if (noteIssue !== null) return method === "POST" ? issueCreditNoteOf(decodeURIComponent(noteIssue[1] ?? ""), body, headers?.["idempotency-key"]) : undefined;
      const noteMatch = /^\/api\/v1\/invoicing\/credit-notes\/([^/]+)$/.exec(path);
      if (noteMatch !== null) return method === "GET" ? creditNoteDetail(decodeURIComponent(noteMatch[1] ?? "")) : undefined;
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
