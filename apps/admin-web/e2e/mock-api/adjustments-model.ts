import { adjustmentPage, adjustmentRecord, adjustmentRequest, problem, type ContractResponse } from "../../src/test/contract-responses.ts";
import { conceptId } from "./catalog-seed.ts";
import { chargeIdOf, type ChargeVoidModel } from "./charge-void-model.ts";
import { SESSION_ACCOUNT, type ModelResponse } from "./session-model.ts";
import type { StatementModel } from "./statement-model.ts";
import { studentId, type StudentRows } from "./students-seed.ts";

/**
 * The adjustment requests of the simulated API (charges-adjustments cut): the five operations below `/api/v1/charges/adjustment-requests`, over requests
 * kept in integer cents for one scenario. It is a thin simulation of the published shape and of only the rules a journey needs: the inbox (status derived
 * from the decision and the clock, never stored; paged, filtered and ordered here), the request (an amount above zero, in the currency of the charge and up
 * to what is outstanding on it; the `Idempotency-Key` kept per request), the four-eyes refusals (the account of the session cannot decide its own request; a
 * decided or expired request cannot be decided again) and the approval, which takes the amount off the charge (its total and what was paid stay) and adds
 * the `ADJUSTMENT` line to the statement. The session of the simulator is one fixed account, so "another administrator" is a request that another account
 * made. The real rules, and their limits, are tested in the backend.
 */
export const ADJUSTMENTS_PATH_PATTERNS = {
  collection: /^\/api\/v1\/charges\/adjustment-requests$/,
  one: /^\/api\/v1\/charges\/adjustment-requests\/([^/]+)$/,
  approve: /^\/api\/v1\/charges\/adjustment-requests\/([^/]+)\/approve$/,
  reject: /^\/api\/v1\/charges\/adjustment-requests\/([^/]+)\/reject$/,
} as const;

/** The account that made the seeded requests: not the account of the session, so the session can decide them. */
export const OTHER_ACCOUNT = "00000000-0000-4000-8000-0000000000a2";

const idOf = (n: number): string => `00000000-0000-4000-8000-${String(500_000 + n).padStart(12, "0")}`;
/** The seeded requests: one pending, one rejected and one that nobody decided in time. */
export const ADJUSTMENT_IDS = { pending: idOf(1), rejected: idOf(2), expired: idOf(3) } as const;

/** How many reads fail first in the `failing-first` behavior: the first try and the two retries of the page. */
const FAILING_READS = 3;
const TRACE_ID = "01J8Z4K2QF9P0X";
const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const REASON_MIN = 20;
const REASON_MAX = 500;
const HOUR_MS = 3_600_000;
const EXPIRY_MS = 72 * HOUR_MS;
const AMOUNT = /^\d{1,10}(\.\d{1,2})?$/;
const STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"] as const;
const SORT_FIELDS = ["requestedAt", "amount"] as const;

export interface AdjustmentsOptions {
  /**
   * `seeded`: one pending request, one rejected and one expired, all on the charges of student 1. `acceptance`: a charge of L 1,500.00 for student 1 and
   * one pending request of L 100.00 on it, made by another account. `empty`: no requests.
   */
  readonly seed: "seeded" | "acceptance" | "empty";
  /** `forbidden`: the person lacks `charges:create` and `ledger:approve`, so every write answers 403. */
  readonly writes: "allowed" | "forbidden";
  /** `failing-first`: the first reads answer 500, then they recover. */
  readonly reads: "ok" | "failing-first";
}

export const DEFAULT_ADJUSTMENTS: AdjustmentsOptions = { seed: "seeded", writes: "allowed", reads: "ok" };

export interface AdjustmentsRequest {
  readonly method: string;
  readonly path: string;
  readonly query: URLSearchParams;
  readonly body?: unknown;
  readonly headers: { readonly "idempotency-key": string | undefined };
}

export interface AdjustmentsModel {
  /** The answer to a request of the cut, or `undefined` when the path is not one of its operations. */
  handle(request: AdjustmentsRequest): ModelResponse | undefined;
}

interface Decision {
  readonly kind: "APPROVED" | "REJECTED";
  readonly decidedAt: string;
  readonly decidedBy: string;
  readonly ledgerTransactionId?: string;
  readonly reason?: string;
}

interface RequestRow {
  readonly id: string;
  readonly chargeId: string;
  readonly studentId: string;
  readonly currency: string;
  readonly cents: number;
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

/** The amount typed as text, in cents, or `undefined` when it is not an amount the server takes. */
function centsOf(text: unknown): number | undefined {
  if (typeof text !== "string" || !AMOUNT.test(text)) return undefined;
  const [whole = "0", fraction = ""] = text.split(".");
  return Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
}

/** Today in Honduras (`yyyy-MM-dd`), the day the approval is dated. */
const todayOf = (now: Date): string =>
  new Intl.DateTimeFormat("en-CA", { timeZone: "America/Tegucigalpa", year: "numeric", month: "2-digit", day: "2-digit" }).format(now);

export function createAdjustmentsModel(
  options: AdjustmentsOptions,
  dependencies: { readonly students: { rows(): Readonly<StudentRows> }; readonly charges: ChargeVoidModel; readonly statement: StatementModel },
  now: () => Date = () => new Date(),
): AdjustmentsModel {
  const ago = (hours: number): string => new Date(now().getTime() - hours * HOUR_MS).toISOString();
  const seededRows = (): RequestRow[] => [
    {
      id: ADJUSTMENT_IDS.pending,
      chargeId: chargeIdOf(1, 0),
      studentId: studentId(1),
      currency: "HNL",
      cents: 10_000,
      reason: "Cobro duplicado de la colegiatura de septiembre",
      requestedBy: OTHER_ACCOUNT,
      requestedAt: ago(1),
    },
    {
      id: ADJUSTMENT_IDS.rejected,
      chargeId: chargeIdOf(1, 1),
      studentId: studentId(1),
      currency: "HNL",
      cents: 5_000,
      reason: "Descuento prometido por la dirección, pendiente de confirmar",
      requestedBy: OTHER_ACCOUNT,
      requestedAt: ago(30),
      decision: { kind: "REJECTED", decidedAt: ago(20), decidedBy: SESSION_ACCOUNT, reason: "El descuento no está autorizado por escrito" },
    },
    {
      id: ADJUSTMENT_IDS.expired,
      chargeId: chargeIdOf(1, 2),
      studentId: studentId(1),
      currency: "HNL",
      cents: 7_500,
      reason: "Error de captura en el cobro de la colegiatura de noviembre",
      requestedBy: OTHER_ACCOUNT,
      requestedAt: ago(80),
    },
  ];
  function acceptanceRows(): RequestRow[] {
    // The charge of the criterion: L 1,500.00 with no tax, so the figures read as the cut note says.
    const chargeId = dependencies.charges.addManual({
      studentId: studentId(1),
      periodStart: "2026-12-01",
      periodEnd: "2026-12-31",
      dueOn: "2026-12-10",
      baseCents: 150_000,
      taxCents: 0,
      conceptId: conceptId(2),
      conceptCode: "MAT",
      conceptName: "Matrícula anual",
      currency: "HNL",
    });
    return [
      {
        id: ADJUSTMENT_IDS.pending,
        chargeId,
        studentId: studentId(1),
        currency: "HNL",
        cents: 10_000,
        reason: "Se cobró de más por un error de captura en la caja",
        requestedBy: OTHER_ACCOUNT,
        requestedAt: ago(1),
      },
    ];
  }
  const rows: RequestRow[] = options.seed === "empty" ? [] : options.seed === "acceptance" ? acceptanceRows() : seededRows();
  const done = new Map<string, { readonly fingerprint: string; readonly response: ModelResponse }>();
  let reads = 0;
  let nextId = 10;
  let nextTransaction = 1;

  function readFailure(): ModelResponse | undefined {
    if (options.reads !== "failing-first") return undefined;
    reads += 1;
    return reads <= FAILING_READS ? failure("internal-error", 500, { traceId: TRACE_ID }) : undefined;
  }

  const expiresAtOf = (row: RequestRow): string => new Date(Date.parse(row.requestedAt) + EXPIRY_MS).toISOString();
  const statusOf = (row: RequestRow): (typeof STATUSES)[number] =>
    row.decision !== undefined ? row.decision.kind : now().getTime() > Date.parse(row.requestedAt) + EXPIRY_MS ? "EXPIRED" : "PENDING";

  function viewOf(row: RequestRow) {
    const facts = dependencies.charges.chargeOf(row.chargeId);
    const student = dependencies.students.rows().students.find((one) => one.id === row.studentId);
    return adjustmentRequest({
      id: row.id,
      chargeId: row.chargeId,
      studentId: row.studentId,
      studentCode: student?.studentCode ?? null,
      conceptCode: facts?.conceptCode ?? null,
      conceptName: facts?.conceptName ?? null,
      periodLabel: facts?.periodLabel ?? null,
      amount: amountOf(row.cents, row.currency),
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

    const key = (row: RequestRow): string | number => (field === "amount" ? row.cents : row.requestedAt);
    const ordered = rows
      .filter((row) => status === null || statusOf(row) === status)
      .filter((row) => studentFilter === null || row.studentId === studentFilter)
      .sort((a, b) => {
        const order = key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0;
        return order !== 0 ? (direction === "desc" ? -order : order) : a.id.localeCompare(b.id);
      });
    return wrap(adjustmentPage(ordered.slice(page * size, (page + 1) * size).map(viewOf), { page, size, total: ordered.length }));
  }

  function reasonProblem(reason: unknown): { field: string; reason: string } | undefined {
    const text = typeof reason === "string" ? reason.trim() : "";
    const length = Array.from(text).length;
    if (length < REASON_MIN || length > REASON_MAX) return { field: "reason", reason: "size" };
    return /[\p{Cc}\p{Cf}]/u.test(text) ? { field: "reason", reason: "pattern" } : undefined;
  }

  /** The refusals that depend on the charge as it is now: it is voided, or the amount is above what is outstanding. */
  function chargeRefusal(chargeId: string, cents: number): ModelResponse | undefined {
    const facts = dependencies.charges.chargeOf(chargeId);
    if (facts === undefined) return failure("resource-not-found", 404);
    if (facts.voided) return failure("charge-not-adjustable", 409);
    if (cents > facts.outstandingCents) return failure("adjustment-exceeds-balance", 409);
    return undefined;
  }

  function request(req: AdjustmentsRequest): ModelResponse {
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
    const bad = reasonProblem(body.reason);
    if (bad !== undefined) errors.push(bad);
    if (typeof body.chargeId !== "string") errors.push({ field: "chargeId", reason: "invalid" });
    if (errors.length > 0) return invalid(errors);

    const fingerprint = `request\n${JSON.stringify(body)}`;
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? previous.response : failure("idempotency-payload-mismatch", 422);

    const chargeId = body.chargeId as string;
    const facts = dependencies.charges.chargeOf(chargeId);
    if (facts === undefined) return failure("resource-not-found", 404);
    // An adjustment is in the currency of the charge it adjusts.
    if (amountBody.currency !== facts.currency) return invalid([{ field: "amount.currency", reason: "invalid" }]);
    const refusal = chargeRefusal(chargeId, cents ?? 0);
    if (refusal !== undefined) return refusal;

    const row: RequestRow = {
      id: idOf(nextId),
      chargeId,
      studentId: facts.studentId,
      currency: facts.currency,
      cents: cents ?? 0,
      reason: (body.reason as string).trim(),
      requestedBy: SESSION_ACCOUNT,
      requestedAt: now().toISOString(),
    };
    nextId += 1;
    rows.push(row);
    const response = wrap(adjustmentRecord(viewOf(row), 201));
    done.set(key, { fingerprint, response });
    return response;
  }

  function decide(kind: "approve" | "reject", id: string, req: AdjustmentsRequest): ModelResponse {
    if (options.writes === "forbidden") return failure("forbidden", 403);
    const key = req.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const row = rows.find((one) => one.id === id);
    if (row === undefined) return failure("resource-not-found", 404);
    let reason: string | undefined;
    if (kind === "reject") {
      const sent: unknown = typeof req.body === "object" && req.body !== null ? (req.body as { reason?: unknown }).reason : undefined;
      const bad = reasonProblem(sent);
      if (bad !== undefined) return invalid([bad]);
      reason = (sent as string).trim();
    }

    const fingerprint = `${kind}\n${id}\n${reason ?? ""}`;
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? previous.response : failure("idempotency-payload-mismatch", 422);

    // The order the server follows: the second person first (so the requester never learns the state of their own request), then a decision already
    // taken, then an expired request, then the charge as it is under lock.
    if (row.requestedBy === SESSION_ACCOUNT) return failure("self-approval-forbidden", 403);
    if (row.decision !== undefined) return failure("adjustment-already-decided", 409);
    if (statusOf(row) === "EXPIRED") return failure("approval-expired", 409);

    const decidedAt = now().toISOString();
    if (kind === "approve") {
      const refusal = chargeRefusal(row.chargeId, row.cents);
      if (refusal !== undefined) return refusal;
      dependencies.charges.adjust(row.chargeId, row.cents);
      const ledgerTransactionId = idOf(900 + nextTransaction);
      nextTransaction += 1;
      dependencies.statement.postAdjustment(row.studentId, row.cents, row.currency, todayOf(now()), ledgerTransactionId, row.reason);
      row.decision = { kind: "APPROVED", decidedAt, decidedBy: SESSION_ACCOUNT, ledgerTransactionId };
    } else {
      row.decision = { kind: "REJECTED", decidedAt, decidedBy: SESSION_ACCOUNT, reason: reason ?? "" };
    }
    const response = wrap(adjustmentRecord(viewOf(row)));
    done.set(key, { fingerprint, response });
    return response;
  }

  return {
    handle(req) {
      const { method, path } = req;
      const patterns = ADJUSTMENTS_PATH_PATTERNS;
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
        return row === undefined ? failure("resource-not-found", 404) : wrap(adjustmentRecord(viewOf(row)));
      }
      return undefined;
    },
  };
}
