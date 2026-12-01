import { manualChargePage, manualChargeRecord, manualChargeRequest, problem, type ContractResponse } from "../../src/test/contract-responses.ts";
import type { PaymentConceptRow } from "./catalog-seed.ts";
import { conceptId } from "./catalog-seed.ts";
import type { ChargeVoidModel } from "./charge-void-model.ts";
import { SESSION_ACCOUNT, type ModelResponse } from "./session-model.ts";
import { studentId, type StudentRows } from "./students-seed.ts";

/**
 * The manual charge requests of the simulated API (charges-manual-charges cut): the five operations below
 * `/api/v1/charges/manual-charge-requests`, over requests kept in integer cents for one scenario. It is a thin simulation of the published shape and of only
 * the rules a journey needs: the inbox (status derived from the decision and the clock, never stored; paged, filtered and ordered here), the request
 * (the tax and the total computed by the simulator, as the server does it, never by the page; the `Idempotency-Key` kept per request), the four-eyes
 * refusals (the account of the session cannot decide its own request; a decided or expired request cannot be decided again) and the approval, which gives
 * the student a `MANUAL` charge. The session of the simulator is one fixed account, so "another administrator" is a request that another account made.
 * The real rules, and their limits, are tested in the backend.
 */
export const MANUAL_CHARGES_PATH_PATTERNS = {
  collection: /^\/api\/v1\/charges\/manual-charge-requests$/,
  one: /^\/api\/v1\/charges\/manual-charge-requests\/([^/]+)$/,
  approve: /^\/api\/v1\/charges\/manual-charge-requests\/([^/]+)\/approve$/,
  reject: /^\/api\/v1\/charges\/manual-charge-requests\/([^/]+)\/reject$/,
} as const;

/** The account that made the seeded requests: not the account of the session, so the session can decide them. */
export const OTHER_ACCOUNT = "00000000-0000-4000-8000-0000000000a2";

const idOf = (n: number): string => `00000000-0000-4000-8000-${String(400_000 + n).padStart(12, "0")}`;
/** The seeded requests: one pending, one rejected and one that nobody decided in time. */
export const MANUAL_CHARGE_IDS = { pending: idOf(1), rejected: idOf(2), expired: idOf(3) } as const;

/** How many reads fail first in the `failing-first` behavior: the first try and the two retries of the page. */
const FAILING_READS = 3;
const TRACE_ID = "01J8Z4K2QF9P0X";
const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const REASON_MIN = 20;
const REASON_MAX = 500;
const HOUR_MS = 3_600_000;
const EXPIRY_MS = 72 * HOUR_MS;
const DAY = /^\d{4}-\d{2}-\d{2}$/;
const AMOUNT = /^\d{1,10}(\.\d{1,2})?$/;
const STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"] as const;
const SORT_FIELDS = ["requestedAt", "dueOn", "total"] as const;
/** The rate the simulator applies to a taxable concept, in percent. */
const TAX_PERCENT = 15;

export interface ManualChargesOptions {
  readonly seed: "seeded" | "empty";
  /** `forbidden`: the person lacks `charges:create` and `charges:approve`, so every write answers 403. */
  readonly writes: "allowed" | "forbidden";
  /** `failing-first`: the first reads answer 500, then they recover. */
  readonly reads: "ok" | "failing-first";
}

export const DEFAULT_MANUAL_CHARGES: ManualChargesOptions = { seed: "seeded", writes: "allowed", reads: "ok" };

export interface ManualChargesRequest {
  readonly method: string;
  readonly path: string;
  readonly query: URLSearchParams;
  readonly body?: unknown;
  readonly headers: { readonly "idempotency-key": string | undefined };
}

export interface ManualChargesModel {
  /** The answer to a request of the cut, or `undefined` when the path is not one of its operations. */
  handle(request: ManualChargesRequest): ModelResponse | undefined;
}

interface Decision {
  readonly kind: "APPROVED" | "REJECTED";
  readonly decidedAt: string;
  readonly decidedBy: string;
  readonly chargeId?: string;
  readonly reason?: string;
}

interface RequestRow {
  readonly id: string;
  readonly studentId: string;
  readonly conceptId: string;
  readonly periodStart: string;
  readonly dueOn: string;
  readonly baseCents: number;
  readonly taxCents: number;
  readonly currency: string;
  readonly reason: string;
  readonly requestedBy: string;
  readonly requestedAt: string;
  decision?: Decision;
}

const wrap = (response: ContractResponse): ModelResponse => ({ ...response, headers: {}, setCookies: [] });
const failure = (code: Parameters<typeof problem>[0], status: number, options: Parameters<typeof problem>[2] = {}): ModelResponse => wrap(problem(code, status, options));
const invalid = (errors: { field: string; reason: string }[]): ModelResponse => failure("validation-failed", 400, { errors });

/** Whole units and two decimals of an amount in cents. */
const amountOf = (cents: number, currency: string): { amount: string; currency: string } => ({
  amount: `${String(Math.floor(cents / 100))}.${String(cents % 100).padStart(2, "0")}`,
  currency,
});

const pad = (n: number): string => String(n).padStart(2, "0");

/** The last day of the month a first day starts, as `YYYY-MM-DD`. */
function monthEnd(periodStart: string): string {
  const [year = 0, month = 1] = periodStart.split("-").map(Number);
  return `${String(year)}-${pad(month)}-${pad(new Date(Date.UTC(year, month, 0)).getUTCDate())}`;
}

/** The latest due date the server takes: 28 days after the last day of the month. */
function latestDue(periodStart: string): string {
  const [year = 0, month = 1, day = 1] = monthEnd(periodStart).split("-").map(Number);
  return new Date(Date.UTC(year, month - 1, day + 28)).toISOString().slice(0, 10);
}

/** The amount typed as text, in cents, or `undefined` when it is not an amount the server takes. */
function centsOf(text: unknown): number | undefined {
  if (typeof text !== "string" || !AMOUNT.test(text)) return undefined;
  const [whole = "0", fraction = ""] = text.split(".");
  return Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
}

export function createManualChargesModel(
  options: ManualChargesOptions,
  dependencies: { readonly students: { rows(): Readonly<StudentRows> }; readonly concepts: () => readonly PaymentConceptRow[]; readonly charges: ChargeVoidModel },
  now: () => Date = () => new Date(),
): ManualChargesModel {
  const ago = (hours: number): string => new Date(now().getTime() - hours * HOUR_MS).toISOString();
  const rows: RequestRow[] =
    options.seed === "empty"
      ? []
      : [
          {
            id: MANUAL_CHARGE_IDS.pending,
            studentId: studentId(1),
            conceptId: conceptId(5),
            periodStart: "2026-11-01",
            dueOn: "2026-11-25",
            baseCents: 23_000,
            taxCents: 0,
            currency: "HNL",
            reason: "Multa por devolver tarde un libro de la biblioteca",
            requestedBy: OTHER_ACCOUNT,
            requestedAt: ago(1),
          },
          {
            id: MANUAL_CHARGE_IDS.rejected,
            studentId: studentId(2),
            conceptId: conceptId(1),
            periodStart: "2026-11-01",
            dueOn: "2026-11-20",
            baseCents: 10_000,
            taxCents: 1_500,
            currency: "HNL",
            reason: "Cobro omitido en el período anterior, a revisar",
            requestedBy: OTHER_ACCOUNT,
            requestedAt: ago(30),
            decision: { kind: "REJECTED", decidedAt: ago(20), decidedBy: SESSION_ACCOUNT, reason: "Ya se cobró en otro cargo del mismo período" },
          },
          {
            id: MANUAL_CHARGE_IDS.expired,
            studentId: studentId(3),
            conceptId: conceptId(5),
            periodStart: "2026-11-01",
            dueOn: "2026-11-15",
            baseCents: 5_000,
            taxCents: 0,
            currency: "HNL",
            reason: "Multa por retraso que nadie llegó a decidir",
            requestedBy: OTHER_ACCOUNT,
            requestedAt: ago(80),
          },
        ];
  const done = new Map<string, { readonly fingerprint: string; readonly response: ModelResponse }>();
  let reads = 0;
  let nextId = 10;

  function readFailure(): ModelResponse | undefined {
    if (options.reads !== "failing-first") return undefined;
    reads += 1;
    return reads <= FAILING_READS ? failure("internal-error", 500, { traceId: TRACE_ID }) : undefined;
  }

  const expiresAtOf = (row: RequestRow): string => new Date(Date.parse(row.requestedAt) + EXPIRY_MS).toISOString();
  const statusOf = (row: RequestRow): (typeof STATUSES)[number] =>
    row.decision !== undefined ? row.decision.kind : now().getTime() > Date.parse(row.requestedAt) + EXPIRY_MS ? "EXPIRED" : "PENDING";

  function viewOf(row: RequestRow) {
    const concept = dependencies.concepts().find((one) => one.id === row.conceptId);
    const student = dependencies.students.rows().students.find((one) => one.id === row.studentId);
    return manualChargeRequest({
      id: row.id,
      studentId: row.studentId,
      studentCode: student?.studentCode ?? null,
      paymentConceptId: row.conceptId,
      conceptCode: concept?.code ?? null,
      conceptName: concept?.name ?? null,
      conceptCategory: concept?.category ?? "OTHER",
      periodStart: row.periodStart,
      periodEnd: monthEnd(row.periodStart),
      periodLabel: row.periodStart.slice(0, 7),
      dueOn: row.dueOn,
      base: amountOf(row.baseCents, row.currency),
      tax: amountOf(row.taxCents, row.currency),
      total: amountOf(row.baseCents + row.taxCents, row.currency),
      ...(concept?.isTaxable === true ? { taxRatePercent: `${String(TAX_PERCENT)}.00` } : {}),
      reason: row.reason,
      status: statusOf(row),
      requestedAt: row.requestedAt,
      requestedBy: row.requestedBy,
      expiresAt: expiresAtOf(row),
      ...(row.decision === undefined ? {} : { decision: row.decision }),
    });
  }

  function list(query: URLSearchParams): ModelResponse {
    const failed = readFailure();
    if (failed !== undefined) return failed;
    const errors: { field: string; reason: string }[] = [];
    const status = query.get("status");
    if (status !== null && !(STATUSES as readonly string[]).includes(status)) errors.push({ field: "status", reason: "pattern" });
    const [field = "requestedAt", direction = "desc"] = (query.get("sort") ?? "requestedAt,desc").split(",");
    if (!(SORT_FIELDS as readonly string[]).includes(field) || (direction !== "asc" && direction !== "desc")) errors.push({ field: "sort", reason: "invalid" });
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) errors.push({ field: "page", reason: "invalid" });
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) errors.push({ field: "size", reason: "invalid" });
    const studentFilter = query.get("studentId");
    if (errors.length > 0) return invalid(errors);

    const key = (row: RequestRow): string | number => (field === "total" ? row.baseCents + row.taxCents : field === "dueOn" ? row.dueOn : row.requestedAt);
    const ordered = rows
      .filter((row) => status === null || statusOf(row) === status)
      .filter((row) => studentFilter === null || row.studentId === studentFilter)
      .sort((a, b) => {
        const order = key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0;
        return order !== 0 ? (direction === "desc" ? -order : order) : a.id.localeCompare(b.id);
      });
    return wrap(manualChargePage(ordered.slice(page * size, (page + 1) * size).map(viewOf), { page, size, total: ordered.length }));
  }

  function request(req: ManualChargesRequest): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    const key = req.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const body = (typeof req.body === "object" && req.body !== null ? req.body : {}) as Record<string, unknown>;
    const amountBody = (typeof body.amount === "object" && body.amount !== null ? body.amount : {}) as Record<string, unknown>;

    const errors: { field: string; reason: string }[] = [];
    const cents = centsOf(amountBody.amount);
    if (cents === undefined) errors.push({ field: "amount.amount", reason: "pattern" });
    else if (cents === 0) errors.push({ field: "amount.amount", reason: "positive" });
    if (amountBody.currency !== "HNL" && amountBody.currency !== "USD") errors.push({ field: "amount.currency", reason: "invalid" });
    const periodStart = typeof body.periodStart === "string" && DAY.test(body.periodStart) && body.periodStart.endsWith("-01") ? body.periodStart : undefined;
    if (periodStart === undefined) errors.push({ field: "periodStart", reason: "invalid" });
    const dueOn = typeof body.dueOn === "string" && DAY.test(body.dueOn) ? body.dueOn : undefined;
    if (dueOn === undefined || (periodStart !== undefined && (dueOn < periodStart || dueOn > latestDue(periodStart)))) errors.push({ field: "dueOn", reason: "invalid" });
    const reason = typeof body.reason === "string" ? body.reason.trim() : "";
    const length = Array.from(reason).length;
    if (length < REASON_MIN || length > REASON_MAX) errors.push({ field: "reason", reason: "size" });
    else if (/[\p{Cc}\p{Cf}]/u.test(reason)) errors.push({ field: "reason", reason: "pattern" });
    if (typeof body.studentId !== "string") errors.push({ field: "studentId", reason: "invalid" });
    if (typeof body.paymentConceptId !== "string") errors.push({ field: "paymentConceptId", reason: "invalid" });
    if (errors.length > 0) return invalid(errors);

    const fingerprint = `request\n${JSON.stringify(body)}`;
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? previous.response : failure("idempotency-payload-mismatch", 422);

    if (!dependencies.students.rows().students.some((one) => one.id === body.studentId)) return failure("resource-not-found", 404);
    const concept = dependencies.concepts().find((one) => one.id === body.paymentConceptId);
    if (concept === undefined) return failure("resource-not-found", 404);
    if (!concept.isActive) return failure("inactive-reference", 409);

    const base = cents ?? 0;
    // The tax is the server's: the simulator rounds it once, half up, to whole cents.
    const taxCents = concept.isTaxable ? Math.floor((base * TAX_PERCENT + 50) / 100) : 0;
    const row: RequestRow = {
      id: idOf(nextId),
      studentId: body.studentId as string,
      conceptId: concept.id,
      periodStart: periodStart ?? "",
      dueOn: dueOn ?? "",
      baseCents: base,
      taxCents,
      currency: amountBody.currency as string,
      reason,
      requestedBy: SESSION_ACCOUNT,
      requestedAt: now().toISOString(),
    };
    nextId += 1;
    rows.push(row);
    const response = wrap(manualChargeRecord(viewOf(row), 201));
    done.set(key, { fingerprint, response });
    return response;
  }

  function decide(kind: "approve" | "reject", id: string, req: ManualChargesRequest): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    const key = req.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const row = rows.find((one) => one.id === id);
    if (row === undefined) return failure("resource-not-found", 404);
    let reason: string | undefined;
    if (kind === "reject") {
      const sent: unknown = typeof req.body === "object" && req.body !== null ? (req.body as { reason?: unknown }).reason : undefined;
      reason = typeof sent === "string" ? sent.trim() : "";
      const length = Array.from(reason).length;
      if (length < REASON_MIN || length > REASON_MAX) return invalid([{ field: "reason", reason: "size" }]);
      if (/[\p{Cc}\p{Cf}]/u.test(reason)) return invalid([{ field: "reason", reason: "pattern" }]);
    }

    const fingerprint = `${kind}\n${id}\n${reason ?? ""}`;
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? previous.response : failure("idempotency-payload-mismatch", 422);

    // The order the server follows: the second person first (so the requester never learns the state of their own request), then a decision already
    // taken, then an expired request.
    if (row.requestedBy === SESSION_ACCOUNT) return failure("self-approval-forbidden", 403);
    if (row.decision !== undefined) return failure("manual-charge-already-decided", 409);
    if (statusOf(row) === "EXPIRED") return failure("approval-expired", 409);

    const decidedAt = now().toISOString();
    if (kind === "approve") {
      const concept = dependencies.concepts().find((one) => one.id === row.conceptId);
      const chargeId = dependencies.charges.addManual({
        studentId: row.studentId,
        periodStart: row.periodStart,
        periodEnd: monthEnd(row.periodStart),
        dueOn: row.dueOn,
        baseCents: row.baseCents,
        taxCents: row.taxCents,
        conceptId: row.conceptId,
        conceptCode: concept?.code ?? "",
        conceptName: concept?.name ?? "",
        currency: row.currency,
      });
      row.decision = { kind: "APPROVED", decidedAt, decidedBy: SESSION_ACCOUNT, chargeId };
    } else {
      row.decision = { kind: "REJECTED", decidedAt, decidedBy: SESSION_ACCOUNT, reason: reason ?? "" };
    }
    const response = wrap(manualChargeRecord(viewOf(row)));
    done.set(key, { fingerprint, response });
    return response;
  }

  return {
    handle(req) {
      const { method, path } = req;
      const patterns = MANUAL_CHARGES_PATH_PATTERNS;
      if (patterns.collection.test(path)) {
        if (method === "GET") return list(req.query);
        if (method === "POST") return request(req);
        return undefined;
      }
      const approving = patterns.approve.exec(path);
      if (method === "POST" && approving !== null) return decide("approve", decodeURIComponent(approving[1] ?? ""), req);
      const rejecting = patterns.reject.exec(path);
      if (method === "POST" && rejecting !== null) return decide("reject", decodeURIComponent(rejecting[1] ?? ""), req);
      const one = patterns.one.exec(path);
      if (method === "GET" && one !== null) {
        const failed = readFailure();
        if (failed !== undefined) return failed;
        const row = rows.find((found) => found.id === decodeURIComponent(one[1] ?? ""));
        return row === undefined ? failure("resource-not-found", 404) : wrap(manualChargeRecord(viewOf(row)));
      }
      return undefined;
    },
  };
}
