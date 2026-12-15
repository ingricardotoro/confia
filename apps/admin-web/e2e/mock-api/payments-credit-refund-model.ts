import { creditRefund, creditRefundPage, problem, type ContractResponse } from "../../src/test/contract-responses.ts";
import type { CashboxModel } from "./cashbox-model.ts";
import type { CreditPayment } from "./payments-credit-model.ts";
import { SESSION_ACCOUNT, type ModelResponse } from "./session-model.ts";
import type { StudentRows } from "./students-seed.ts";

/**
 * The refund of the credit of a student to a guardian in the simulated API (payments-credit-refund cut): the eight operations below
 * `/api/v1/payments/credit-refunds`. It is a thin simulation of the published shape and of only the rules a journey needs, in integer cents for one scenario.
 * A request (`payments:void`) names the student, a guardian (the simulator does not check the link: the real rule, a current link, is the backend's), a method
 * (cash or transfer), an amount of lempiras no greater than the credit and a reason of 20 to 500 characters; it is born pending and writes nothing else. It
 * expires after 72 hours (409 `approval-expired`); the person who made it cannot decide it (403 `self-approval-forbidden`) and another person approves it (the
 * amount is reserved from the payments of the student, oldest first, so the credit falls and nothing is posted) or rejects it with a reason; an approved one is
 * cancelled with a reason (the reservation is released) or delivered: in cash by the person with their open cashbox (409 `cash-session-not-open`, 409
 * `cash-expected-negative`), by transfer with a bank and a reference; only then the statement gets a `REFUND` line. A request decided before is 409
 * `credit-refund-already-decided`, one not yet approved 409 `credit-refund-not-approved`. The `Idempotency-Key` is required, the same key and body answer the
 * same result and another body is 422 `idempotency-payload-mismatch`. The list is paged and ordered by the server, newest first. Only one account signs in, so the
 * requests made by another person are seeded. Every figure is the SIMULATED SERVER'S, in cents: the page under test does none. The real rules, and their limits
 * (locks, concurrency, the database), are tested in the backend.
 */
export const REFUND_PATH_PATTERNS = {
  refunds: /^\/api\/v1\/payments\/credit-refunds$/,
  refund: /^\/api\/v1\/payments\/credit-refunds\/([^/]+)$/,
  action: /^\/api\/v1\/payments\/credit-refunds\/([^/]+)\/(approve|reject|cancel|deliver-cash|deliver-transfer)$/,
} as const;

const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const REASON_MIN = 20;
const REASON_MAX = 500;
const AMOUNT = /^\d{1,10}(\.\d{1,2})?$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED", "CANCELLED", "DELIVERED"] as const;
const METHODS = ["CASH", "BANK_TRANSFER"] as const;
const TRACE_ID = "01J8Z4K2QF9P0X";
/** A request nobody decided in 72 hours is expired. */
const EXPIRY_MS = 72 * 3_600_000;

export interface RefundRequest {
  readonly method: string;
  readonly path: string;
  readonly query: URLSearchParams;
  readonly body?: unknown;
  readonly headers: { readonly "idempotency-key": string | undefined };
}

interface RefundLine {
  readonly paymentId: string;
  readonly cents: number;
}

/** One request the simulator keeps, in cents. Its state is derived from its decisions and the clock, as the server does. */
export interface RefundRow {
  readonly id: string;
  readonly studentId: string;
  readonly guardianId: string;
  readonly method: (typeof METHODS)[number];
  readonly cents: number;
  readonly reason: string;
  readonly requestedAt: string;
  readonly requestedBy: string;
  decision?: { readonly kind: "APPROVED" | "REJECTED"; readonly decidedAt: string; readonly decidedBy: string; readonly reason?: string };
  cancellation?: { readonly cancelledAt: string; readonly cancelledBy: string; readonly reason: string };
  delivery?: { readonly deliveredAt: string; readonly deliveredBy: string; readonly ledgerTransactionId: string; readonly bankName?: string; readonly bankReference?: string };
  lines: readonly RefundLine[];
}

export interface RefundModel {
  /** The answer to a request of the cut, or `undefined` when the path is not one of its operations. */
  handle(request: RefundRequest): ModelResponse | undefined;
  /** Seeds a request made by someone else; an approved one reserves its amount from the payments, as the server does. */
  seed(row: RefundRow): void;
  /** The requests the simulator kept, in order. */
  refunds(): readonly RefundRow[];
}

export interface RefundDependencies {
  readonly payments: () => readonly CreditPayment[];
  readonly students: { rows(): Readonly<StudentRows> };
  readonly cashbox: Pick<CashboxModel, "hasOpenSession" | "recordRefundOut">;
  readonly access: "allowed" | "forbidden";
  /** The failure the reads of the scenario have first (`failing-first`), when it is time for one. */
  readonly readFailure: () => ModelResponse | undefined;
  readonly now: () => Date;
  /** Posts the line of a delivered refund to the statement of the student: a debit `REFUND` line that takes the credit out. */
  readonly post: (studentId: string, cents: number, effectiveOn: string, transactionId: string) => void;
  /** Tells the payments model a write took effect, so its journal lists it in order with the rest. */
  readonly record: (
    operation: "request-credit-refund" | "approve-credit-refund" | "reject-credit-refund" | "cancel-credit-refund" | "deliver-credit-refund",
    requestId: string,
    idempotencyKey: string,
  ) => void;
}

const wrap = (response: ContractResponse): ModelResponse => ({ ...response, headers: {}, setCookies: [] });
const failure = (code: Parameters<typeof problem>[0], status: number, options: Parameters<typeof problem>[2] = {}): ModelResponse => wrap(problem(code, status, options));
const invalid = (errors: { field: string; reason: string }[]): ModelResponse => failure("validation-failed", 400, { errors });
const amountOf = (cents: number): { amount: string; currency: string } => ({ amount: `${String(Math.floor(cents / 100))}.${String(cents % 100).padStart(2, "0")}`, currency: "HNL" });
/** The cents of an amount the format check already took: whole units and up to two decimals, read as text. */
const centsOf = (amount: string): number => {
  const [whole = "0", fraction = ""] = amount.split(".");
  return Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
};
const idOf = (n: number): string => `00000000-0000-4000-8000-${String(700_000 + n).padStart(12, "0")}`;
export const refundId = idOf;

const byOldest = (a: CreditPayment, b: CreditPayment): number =>
  a.receivedOn.localeCompare(b.receivedOn) || a.registeredAt.localeCompare(b.registeredAt) || a.id.localeCompare(b.id);

export function createRefundModel(dependencies: RefundDependencies): RefundModel {
  const rows: RefundRow[] = [];
  const done = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  let counter = 100;

  const studentRow = (id: string) => dependencies.students.rows().students.find((row) => row.id === id);
  const contributing = (studentId: string) =>
    dependencies.payments().filter((payment) => payment.studentId === studentId && payment.status === "confirmed" && payment.unallocatedCents > 0).sort(byOldest);
  const creditOf = (studentId: string): number => contributing(studentId).reduce((sum, payment) => sum + payment.unallocatedCents, 0);

  const statusOf = (row: RefundRow): (typeof STATUSES)[number] => {
    if (row.delivery !== undefined) return "DELIVERED";
    if (row.cancellation !== undefined) return "CANCELLED";
    if (row.decision !== undefined) return row.decision.kind;
    return dependencies.now().getTime() >= new Date(row.requestedAt).getTime() + EXPIRY_MS ? "EXPIRED" : "PENDING";
  };
  const expiresAtOf = (row: RefundRow): string => new Date(new Date(row.requestedAt).getTime() + EXPIRY_MS).toISOString();

  function bodyOf(row: RefundRow) {
    const { decision, cancellation, delivery } = row;
    return creditRefund({
      id: row.id,
      studentId: row.studentId,
      ...(studentRow(row.studentId) === undefined ? {} : { studentCode: studentRow(row.studentId)?.studentCode as string }),
      guardianId: row.guardianId,
      method: row.method,
      amount: amountOf(row.cents),
      reason: row.reason,
      status: statusOf(row),
      requestedBy: row.requestedBy,
      requestedAt: row.requestedAt,
      expiresAt: expiresAtOf(row),
      ...(decision === undefined
        ? {}
        : { decision: { kind: decision.kind, decidedAt: decision.decidedAt, decidedBy: decision.decidedBy, ...(decision.reason === undefined ? {} : { reason: decision.reason }) } }),
      ...(cancellation === undefined ? {} : { cancellation }),
      ...(delivery === undefined ? {} : { delivery }),
      lines: row.lines.map((line) => ({ paymentId: line.paymentId, amount: amountOf(line.cents) })),
    });
  }
  const answer = (row: RefundRow, status = 200): ModelResponse => wrap({ status, body: bodyOf(row), contentType: "application/json" });

  /** What the payments of the student give for `cents`, oldest payment first, and take out of their free amount: the reservation of an approval. */
  function reserve(studentId: string, cents: number): readonly RefundLine[] {
    const lines: RefundLine[] = [];
    let wanted = cents;
    for (const payment of contributing(studentId)) {
      if (wanted <= 0) break;
      const take = Math.min(payment.unallocatedCents, wanted);
      payment.unallocatedCents -= take;
      lines.push({ paymentId: payment.id, cents: take });
      wanted -= take;
    }
    return lines;
  }

  /** Gives the reservation back to the payments it was taken from. */
  function release(row: RefundRow): void {
    for (const line of row.lines) {
      const payment = dependencies.payments().find((candidate) => candidate.id === line.paymentId);
      if (payment !== undefined) payment.unallocatedCents += line.cents;
    }
  }

  function list(request: RefundRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const failed = dependencies.readFailure();
    if (failed !== undefined) return failed;
    const { query } = request;
    const errors: { field: string; reason: string }[] = [];
    const studentId = query.get("studentId");
    if (studentId !== null && !UUID.test(studentId)) errors.push({ field: "studentId", reason: "invalid" });
    const status = query.get("status");
    if (status !== null && !(STATUSES as readonly string[]).includes(status)) errors.push({ field: "status", reason: "invalid" });
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) errors.push({ field: "page", reason: "invalid" });
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) errors.push({ field: "size", reason: "invalid" });
    if (errors.length > 0) return invalid(errors);

    const ordered = rows
      .filter((row) => (studentId === null || row.studentId === studentId) && (status === null || statusOf(row) === status))
      .sort((a, b) => b.requestedAt.localeCompare(a.requestedAt) || b.id.localeCompare(a.id));
    return wrap(creditRefundPage(ordered.slice(page * size, (page + 1) * size).map(bodyOf), { page, size, total: ordered.length }));
  }

  const reasonErrors = (reason: unknown): { field: string; reason: string }[] => {
    if (typeof reason !== "string") return [{ field: "reason", reason: reason === undefined ? "required" : "invalid" }];
    const length = Array.from(reason.trim()).length;
    return length < REASON_MIN || length > REASON_MAX ? [{ field: "reason", reason: "size" }] : [];
  };

  function requestRefund(request: RefundRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const key = request.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const body = (typeof request.body === "object" && request.body !== null ? request.body : {}) as {
      studentId?: unknown;
      guardianId?: unknown;
      method?: unknown;
      amount?: { amount?: unknown; currency?: unknown };
      reason?: unknown;
    };
    const errors: { field: string; reason: string }[] = [];
    if (typeof body.studentId !== "string" || !UUID.test(body.studentId)) errors.push({ field: "studentId", reason: body.studentId === undefined ? "required" : "invalid" });
    if (typeof body.guardianId !== "string" || !UUID.test(body.guardianId)) errors.push({ field: "guardianId", reason: body.guardianId === undefined ? "required" : "invalid" });
    if (typeof body.method !== "string" || !(METHODS as readonly string[]).includes(body.method)) errors.push({ field: "method", reason: body.method === undefined ? "required" : "invalid" });
    const amount = body.amount?.amount;
    if (typeof amount !== "string" || !AMOUNT.test(amount)) errors.push({ field: "amount.amount", reason: amount === undefined ? "required" : "pattern" });
    else if (!/[1-9]/.test(amount)) errors.push({ field: "amount.amount", reason: "positive" });
    if (body.amount?.currency !== "HNL") errors.push({ field: "amount.currency", reason: body.amount?.currency === undefined ? "required" : "pattern" });
    errors.push(...reasonErrors(body.reason));
    if (
      errors.length > 0 ||
      typeof body.studentId !== "string" ||
      typeof body.guardianId !== "string" ||
      typeof body.method !== "string" ||
      typeof amount !== "string" ||
      typeof body.reason !== "string"
    ) {
      return invalid(errors);
    }
    if (studentRow(body.studentId) === undefined) return failure("resource-not-found", 404);

    const reason = body.reason.trim();
    const cents = centsOf(amount);
    const fingerprint = JSON.stringify(["request-credit-refund", SESSION_ACCOUNT, body.studentId, body.guardianId, body.method, cents, reason]);
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);

    if (cents > creditOf(body.studentId)) return failure("refund-exceeds-available", 422, { traceId: TRACE_ID });

    counter += 1;
    const row: RefundRow = {
      id: idOf(counter),
      studentId: body.studentId,
      guardianId: body.guardianId,
      method: body.method as RefundRow["method"],
      cents,
      reason,
      requestedAt: dependencies.now().toISOString(),
      requestedBy: SESSION_ACCOUNT,
      lines: [],
    };
    rows.push(row);
    const response = { status: 201, body: bodyOf(row), contentType: "application/json" };
    done.set(key, { fingerprint, response });
    dependencies.record("request-credit-refund", row.id, key);
    return wrap(response);
  }

  function act(id: string, action: "approve" | "reject" | "cancel" | "deliver-cash" | "deliver-transfer", request: RefundRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const key = request.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const input = (typeof request.body === "object" && request.body !== null ? request.body : {}) as { reason?: unknown; bankName?: unknown; reference?: unknown };
    const errors: { field: string; reason: string }[] = [];
    if (action === "reject" || action === "cancel") errors.push(...reasonErrors(input.reason));
    if (action === "deliver-transfer") {
      const bank = typeof input.bankName === "string" ? Array.from(input.bankName.trim()).length : 0;
      const reference = typeof input.reference === "string" ? Array.from(input.reference.trim()).length : 0;
      if (bank < 1 || bank > 80) errors.push({ field: "bankName", reason: bank === 0 ? "required" : "size" });
      if (reference < 4 || reference > 40) errors.push({ field: "reference", reason: reference === 0 ? "required" : "size" });
    }
    if (errors.length > 0) return invalid(errors);
    const row = rows.find((candidate) => candidate.id === id);
    if (row === undefined) return failure("resource-not-found", 404);

    const text = (value: unknown): string => (typeof value === "string" ? value.trim() : "");
    const fingerprint = JSON.stringify([`${action}-credit-refund`, SESSION_ACCOUNT, id, text(input.reason), text(input.bankName), text(input.reference)]);
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);

    const state = statusOf(row);
    const now = dependencies.now().toISOString();
    if (action === "approve" || action === "reject") {
      if (state !== "PENDING" && state !== "EXPIRED") return failure("credit-refund-already-decided", 409, { traceId: TRACE_ID });
      if (state === "EXPIRED") return failure("approval-expired", 409, { traceId: TRACE_ID });
      if (row.requestedBy === SESSION_ACCOUNT) return failure("self-approval-forbidden", 403, { traceId: TRACE_ID });
      if (action === "approve") {
        // The amount is judged again against the credit now, as the server does under its lock, and reserved from the payments of the student.
        if (row.cents > creditOf(row.studentId)) return failure("refund-exceeds-available", 422, { traceId: TRACE_ID });
        row.lines = reserve(row.studentId, row.cents);
        row.decision = { kind: "APPROVED", decidedAt: now, decidedBy: SESSION_ACCOUNT };
      } else {
        row.decision = { kind: "REJECTED", decidedAt: now, decidedBy: SESSION_ACCOUNT, reason: text(input.reason) };
      }
    } else {
      if (state === "PENDING" || state === "EXPIRED") return failure("credit-refund-not-approved", 409, { traceId: TRACE_ID });
      if (state !== "APPROVED") return failure("credit-refund-already-decided", 409, { traceId: TRACE_ID });
      if (action === "cancel") {
        release(row);
        row.cancellation = { cancelledAt: now, cancelledBy: SESSION_ACCOUNT, reason: text(input.reason) };
      } else {
        if ((action === "deliver-cash") !== (row.method === "CASH")) return invalid([{ field: "method", reason: "invalid" }]);
        if (action === "deliver-cash") {
          if (!dependencies.cashbox.hasOpenSession()) return failure("cash-session-not-open", 409, { traceId: TRACE_ID });
          if (dependencies.cashbox.recordRefundOut(row.cents) === "would-go-negative") return failure("cash-expected-negative", 409, { traceId: TRACE_ID });
        }
        const ledgerTransactionId = idOf(500 + rows.indexOf(row));
        row.delivery = {
          deliveredAt: now,
          deliveredBy: SESSION_ACCOUNT,
          ledgerTransactionId,
          ...(action === "deliver-transfer" ? { bankName: text(input.bankName), bankReference: text(input.reference) } : {}),
        };
        // The entry is dated the day of the delivery in Honduras, as the server does.
        const today = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Tegucigalpa", year: "numeric", month: "2-digit", day: "2-digit" }).format(dependencies.now());
        dependencies.post(row.studentId, row.cents, today, ledgerTransactionId);
      }
    }
    const response = { status: 200, body: bodyOf(row), contentType: "application/json" };
    done.set(key, { fingerprint, response });
    const operations = { approve: "approve-credit-refund", reject: "reject-credit-refund", cancel: "cancel-credit-refund", "deliver-cash": "deliver-credit-refund", "deliver-transfer": "deliver-credit-refund" } as const;
    dependencies.record(operations[action], row.id, key);
    return wrap(response);
  }

  return {
    handle(request) {
      const { method, path } = request;
      if (REFUND_PATH_PATTERNS.refunds.test(path)) {
        if (method === "GET") return list(request);
        if (method === "POST") return requestRefund(request);
        return undefined;
      }
      const acting = REFUND_PATH_PATTERNS.action.exec(path);
      if (method === "POST" && acting !== null) return act(decodeURIComponent(acting[1] ?? ""), acting[2] as Parameters<typeof act>[1], request);
      const detail = REFUND_PATH_PATTERNS.refund.exec(path);
      if (method === "GET" && detail !== null) {
        if (dependencies.access === "forbidden") return failure("forbidden", 403);
        const failed = dependencies.readFailure();
        if (failed !== undefined) return failed;
        const found = rows.find((row) => row.id === decodeURIComponent(detail[1] ?? ""));
        return found === undefined ? failure("resource-not-found", 404) : answer(found);
      }
      return undefined;
    },
    seed: (row) => {
      // An approved request that nobody cancelled or delivered holds its reservation, as the server does.
      if (row.decision?.kind === "APPROVED" && row.lines.length === 0) row.lines = reserve(row.studentId, row.cents);
      rows.push(row);
    },
    refunds: () => rows,
  };
}
