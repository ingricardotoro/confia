import {
  creditLine,
  creditSiblings,
  creditTransfer,
  creditTransferPage,
  problem,
  type ContractResponse,
} from "../../src/test/contract-responses.ts";
import type { ChargeVoidModel } from "./charge-void-model.ts";
import type { CreditPayment } from "./payments-credit-model.ts";
import { SESSION_ACCOUNT, type ModelResponse } from "./session-model.ts";
import type { StudentRows } from "./students-seed.ts";

/**
 * The transfer of the credit of a student to a sibling in the simulated API (payments-credit-transfer cut): the six operations below
 * `/api/v1/payments/credit-transfers`. It is a thin simulation of the published shape and of only the rules a journey needs, in integer cents for one
 * scenario. Siblings: students of the registry that share a surname (the simulator has no guardians, and the pairs of the seeded registry are two for each
 * surname); the real rule, a shared active guardian, is the backend's. A request (`payments:void`) names the student that gives, the sibling, an amount of
 * lempiras and a reason of 20 to 500 characters; it is born pending and writes nothing else. The amount cannot be above the credit of the giver or what the
 * sibling owes (422 `transfer-exceeds-available`, judged again when it is approved); a student that is no sibling is 422 `not-a-sibling`. It expires after
 * 72 hours (409 `approval-expired`); the person who made it cannot decide it (403 `self-approval-forbidden`) and another person approves it (the payments of
 * the giver, oldest first, are spread over the open charges of the sibling in the order of a registration, the statements of both get a `CREDIT_TRANSFER`
 * line) or rejects it with a reason; a request decided before is 409 `credit-transfer-already-decided`. The `Idempotency-Key` is required, the same key and
 * body answer the same result and another body is 422 `idempotency-payload-mismatch`. The list is paged and ordered by the server, newest first, and holds the
 * transfers the student gives or receives. Only one account signs in, so the requests made by another person are seeded. Every figure is the SIMULATED
 * SERVER'S, in cents: the page under test does none. The real rules, and their limits (locks, concurrency, the database), are tested in the backend.
 */
export const TRANSFER_PATH_PATTERNS = {
  siblings: /^\/api\/v1\/payments\/credit-transfers\/siblings$/,
  transfers: /^\/api\/v1\/payments\/credit-transfers$/,
  transfer: /^\/api\/v1\/payments\/credit-transfers\/([^/]+)$/,
  approve: /^\/api\/v1\/payments\/credit-transfers\/([^/]+)\/approve$/,
  reject: /^\/api\/v1\/payments\/credit-transfers\/([^/]+)\/reject$/,
} as const;

const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const REASON_MIN = 20;
const REASON_MAX = 500;
const AMOUNT = /^\d{1,10}(\.\d{1,2})?$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"] as const;
const TRACE_ID = "01J8Z4K2QF9P0X";
/** A request nobody decided in 72 hours is expired. */
const EXPIRY_MS = 72 * 3_600_000;

export interface TransferRequest {
  readonly method: string;
  readonly path: string;
  readonly query: URLSearchParams;
  readonly body?: unknown;
  readonly headers: { readonly "idempotency-key": string | undefined };
}

interface TransferLine {
  readonly paymentId: string;
  readonly chargeId: string;
  readonly conceptCode: string;
  readonly conceptName: string;
  readonly periodLabel: string;
  readonly dueOn: string;
  readonly cents: number;
}

/** One request the simulator keeps, in cents. Its state is derived from its decision and the clock, as the server does. */
export interface TransferRow {
  readonly id: string;
  readonly fromStudentId: string;
  readonly toStudentId: string;
  readonly cents: number;
  readonly reason: string;
  readonly requestedAt: string;
  readonly requestedBy: string;
  decision?: { readonly kind: "APPROVED" | "REJECTED"; readonly decidedAt: string; readonly decidedBy: string; readonly reason?: string; readonly ledgerTransactionId?: string };
  lines: readonly TransferLine[];
}

export interface TransferModel {
  /** The answer to a request of the cut, or `undefined` when the path is not one of its operations. */
  handle(request: TransferRequest): ModelResponse | undefined;
  /** Seeds a request made by someone else. */
  seed(row: TransferRow): void;
  /** The requests the simulator kept, in order. */
  transfers(): readonly TransferRow[];
}

export interface TransferDependencies {
  readonly payments: () => readonly CreditPayment[];
  readonly charges: Pick<ChargeVoidModel, "payable" | "cover">;
  readonly students: { rows(): Readonly<StudentRows> };
  readonly access: "allowed" | "forbidden";
  /** The failure the reads of the scenario have first (`failing-first`), when it is time for one. */
  readonly readFailure: () => ModelResponse | undefined;
  readonly now: () => Date;
  /** Posts the two lines of an approved transfer to the statements: the giver is debited and the sibling credited. */
  readonly post: (fromStudentId: string, toStudentId: string, cents: number, effectiveOn: string, transactionId: string) => void;
  /** Tells the payments model a write took effect, so its journal lists it in order with the rest. */
  readonly record: (operation: "request-credit-transfer" | "approve-credit-transfer" | "reject-credit-transfer", requestId: string, idempotencyKey: string) => void;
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
const idOf = (n: number): string => `00000000-0000-4000-8000-${String(800_000 + n).padStart(12, "0")}`;
export const transferId = idOf;

const byOldest = (a: CreditPayment, b: CreditPayment): number =>
  a.receivedOn.localeCompare(b.receivedOn) || a.registeredAt.localeCompare(b.registeredAt) || a.id.localeCompare(b.id);

export function createTransferModel(dependencies: TransferDependencies): TransferModel {
  const rows: TransferRow[] = [];
  const done = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  let counter = 100;

  const studentRow = (id: string) => dependencies.students.rows().students.find((row) => row.id === id);
  const areSiblings = (a: string, b: string): boolean => a !== b && studentRow(a) !== undefined && studentRow(a)?.lastName === studentRow(b)?.lastName && studentRow(b) !== undefined;
  const siblingsOf = (id: string) => dependencies.students.rows().students.filter((row) => areSiblings(id, row.id));
  const debtOf = (studentId: string): number => dependencies.charges.payable(studentId).reduce((sum, charge) => sum + charge.outstandingCents, 0);
  const contributing = (studentId: string) =>
    dependencies.payments().filter((payment) => payment.studentId === studentId && payment.status === "confirmed" && payment.unallocatedCents > 0).sort(byOldest);
  const creditOf = (studentId: string): number => contributing(studentId).reduce((sum, payment) => sum + payment.unallocatedCents, 0);

  const statusOf = (row: TransferRow): (typeof STATUSES)[number] =>
    row.decision !== undefined ? row.decision.kind : dependencies.now().getTime() >= new Date(row.requestedAt).getTime() + EXPIRY_MS ? "EXPIRED" : "PENDING";
  const expiresAtOf = (row: TransferRow): string => new Date(new Date(row.requestedAt).getTime() + EXPIRY_MS).toISOString();

  function bodyOf(row: TransferRow) {
    const { decision } = row;
    return creditTransfer({
      id: row.id,
      fromStudentId: row.fromStudentId,
      toStudentId: row.toStudentId,
      ...(studentRow(row.fromStudentId) === undefined ? {} : { fromStudentCode: studentRow(row.fromStudentId)?.studentCode as string }),
      ...(studentRow(row.toStudentId) === undefined ? {} : { toStudentCode: studentRow(row.toStudentId)?.studentCode as string }),
      amount: amountOf(row.cents),
      reason: row.reason,
      status: statusOf(row),
      requestedBy: row.requestedBy,
      requestedAt: row.requestedAt,
      expiresAt: expiresAtOf(row),
      ...(decision === undefined
        ? {}
        : {
            decision: {
              kind: decision.kind,
              decidedAt: decision.decidedAt,
              decidedBy: decision.decidedBy,
              ...(decision.reason === undefined ? {} : { reason: decision.reason }),
              ...(decision.ledgerTransactionId === undefined ? {} : { ledgerTransactionId: decision.ledgerTransactionId }),
            },
          }),
      lines: row.lines.map((line) =>
        creditLine({ paymentId: line.paymentId, chargeId: line.chargeId, conceptCode: line.conceptCode, conceptName: line.conceptName, periodLabel: line.periodLabel, dueOn: line.dueOn, amount: amountOf(line.cents) }),
      ),
    });
  }
  const answer = (row: TransferRow, status = 200): ModelResponse => wrap({ status, body: bodyOf(row), contentType: "application/json" });

  /** What the giver's payments would give to which open charge of the sibling for `cents`, oldest payment first and charges in the order of a registration. */
  function planFor(fromStudentId: string, toStudentId: string, cents: number): readonly TransferLine[] {
    const open = dependencies.charges.payable(toStudentId).map((charge) => ({ ...charge, left: charge.outstandingCents }));
    const lines: TransferLine[] = [];
    let wanted = cents;
    for (const payment of contributing(fromStudentId)) {
      let left = Math.min(payment.unallocatedCents, wanted);
      for (const charge of open) {
        if (left <= 0) break;
        if (charge.left <= 0) continue;
        const take = Math.min(left, charge.left);
        lines.push({ paymentId: payment.id, chargeId: charge.id, conceptCode: charge.conceptCode, conceptName: charge.conceptName, periodLabel: charge.periodLabel, dueOn: charge.dueOn, cents: take });
        charge.left -= take;
        left -= take;
        wanted -= take;
      }
      if (wanted <= 0) break;
    }
    return lines;
  }

  function siblings(request: TransferRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const failed = dependencies.readFailure();
    if (failed !== undefined) return failed;
    const studentId = request.query.get("studentId");
    if (studentId === null || !UUID.test(studentId)) return invalid([{ field: "studentId", reason: studentId === null ? "required" : "invalid" }]);
    if (studentRow(studentId) === undefined) return failure("resource-not-found", 404);
    return wrap(
      creditSiblings(
        siblingsOf(studentId).map((sibling) => ({
          studentId: sibling.id,
          studentCode: sibling.studentCode,
          firstName: sibling.firstName,
          lastName: sibling.lastName,
          debts: debtOf(sibling.id) > 0 ? [{ currency: "HNL" as const, owed: amountOf(debtOf(sibling.id)) }] : [],
        })),
        studentId,
      ),
    );
  }

  function list(request: TransferRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const failed = dependencies.readFailure();
    if (failed !== undefined) return failed;
    const { query } = request;
    const errors: { field: string; reason: string }[] = [];
    const studentId = query.get("studentId");
    if (studentId === null || !UUID.test(studentId)) errors.push({ field: "studentId", reason: studentId === null ? "required" : "invalid" });
    const status = query.get("status");
    if (status !== null && !(STATUSES as readonly string[]).includes(status)) errors.push({ field: "status", reason: "invalid" });
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) errors.push({ field: "page", reason: "invalid" });
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) errors.push({ field: "size", reason: "invalid" });
    if (errors.length > 0 || studentId === null) return invalid(errors);
    if (studentRow(studentId) === undefined) return failure("resource-not-found", 404);

    const ordered = rows
      .filter((row) => (row.fromStudentId === studentId || row.toStudentId === studentId) && (status === null || statusOf(row) === status))
      .sort((a, b) => b.requestedAt.localeCompare(a.requestedAt) || b.id.localeCompare(a.id));
    return wrap(creditTransferPage(ordered.slice(page * size, (page + 1) * size).map(bodyOf), { page, size, total: ordered.length }));
  }

  const reasonErrors = (reason: unknown): { field: string; reason: string }[] => {
    if (typeof reason !== "string") return [{ field: "reason", reason: reason === undefined ? "required" : "invalid" }];
    const length = Array.from(reason.trim()).length;
    return length < REASON_MIN || length > REASON_MAX ? [{ field: "reason", reason: "size" }] : [];
  };

  function requestTransfer(request: TransferRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const key = request.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const body = (typeof request.body === "object" && request.body !== null ? request.body : {}) as { fromStudentId?: unknown; toStudentId?: unknown; amount?: { amount?: unknown; currency?: unknown }; reason?: unknown };
    const errors: { field: string; reason: string }[] = [];
    if (typeof body.fromStudentId !== "string" || !UUID.test(body.fromStudentId)) errors.push({ field: "fromStudentId", reason: body.fromStudentId === undefined ? "required" : "invalid" });
    if (typeof body.toStudentId !== "string" || !UUID.test(body.toStudentId)) errors.push({ field: "toStudentId", reason: body.toStudentId === undefined ? "required" : "invalid" });
    const amount = body.amount?.amount;
    if (typeof amount !== "string" || !AMOUNT.test(amount)) errors.push({ field: "amount.amount", reason: amount === undefined ? "required" : "pattern" });
    else if (!/[1-9]/.test(amount)) errors.push({ field: "amount.amount", reason: "positive" });
    if (body.amount?.currency !== "HNL") errors.push({ field: "amount.currency", reason: body.amount?.currency === undefined ? "required" : "pattern" });
    errors.push(...reasonErrors(body.reason));
    if (errors.length > 0 || typeof body.fromStudentId !== "string" || typeof body.toStudentId !== "string" || typeof amount !== "string" || typeof body.reason !== "string") return invalid(errors);
    if (studentRow(body.fromStudentId) === undefined || studentRow(body.toStudentId) === undefined) return failure("resource-not-found", 404);

    const reason = body.reason.trim();
    const fingerprint = JSON.stringify(["request-credit-transfer", SESSION_ACCOUNT, body.fromStudentId, body.toStudentId, centsOf(amount), reason]);
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);

    if (!areSiblings(body.fromStudentId, body.toStudentId)) return failure("not-a-sibling", 422, { traceId: TRACE_ID });
    const cents = centsOf(amount);
    if (cents > creditOf(body.fromStudentId) || cents > debtOf(body.toStudentId)) return failure("transfer-exceeds-available", 422, { traceId: TRACE_ID });

    counter += 1;
    const row: TransferRow = {
      id: idOf(counter),
      fromStudentId: body.fromStudentId,
      toStudentId: body.toStudentId,
      cents,
      reason,
      requestedAt: dependencies.now().toISOString(),
      requestedBy: SESSION_ACCOUNT,
      lines: [],
    };
    rows.push(row);
    const response = { status: 201, body: bodyOf(row), contentType: "application/json" };
    done.set(key, { fingerprint, response });
    dependencies.record("request-credit-transfer", row.id, key);
    return wrap(response);
  }

  function decide(id: string, kind: "approve" | "reject", request: TransferRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const key = request.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const reason = (typeof request.body === "object" && request.body !== null ? (request.body as { reason?: unknown }).reason : undefined);
    if (kind === "reject") {
      const errors = reasonErrors(reason);
      if (errors.length > 0) return invalid(errors);
    }
    const row = rows.find((candidate) => candidate.id === id);
    if (row === undefined) return failure("resource-not-found", 404);

    const fingerprint = JSON.stringify([`${kind}-credit-transfer`, SESSION_ACCOUNT, id, kind === "reject" ? (reason as string).trim() : ""]);
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);

    const state = statusOf(row);
    if (state === "APPROVED" || state === "REJECTED") return failure("credit-transfer-already-decided", 409, { traceId: TRACE_ID });
    if (state === "EXPIRED") return failure("approval-expired", 409, { traceId: TRACE_ID });
    if (row.requestedBy === SESSION_ACCOUNT) return failure("self-approval-forbidden", 403, { traceId: TRACE_ID });

    const decidedAt = dependencies.now().toISOString();
    if (kind === "approve") {
      // The amount is judged again against what the giver has and the sibling owes now, as the server does under its lock.
      if (row.cents > creditOf(row.fromStudentId) || row.cents > debtOf(row.toStudentId)) return failure("transfer-exceeds-available", 422, { traceId: TRACE_ID });
      const lines = planFor(row.fromStudentId, row.toStudentId, row.cents);
      for (const line of lines) {
        const payment = dependencies.payments().find((candidate) => candidate.id === line.paymentId) as CreditPayment;
        payment.allocations = [
          ...payment.allocations,
          { chargeId: line.chargeId, conceptCode: line.conceptCode, conceptName: line.conceptName, periodLabel: line.periodLabel, dueOn: line.dueOn, cents: line.cents },
        ];
        payment.unallocatedCents -= line.cents;
        dependencies.charges.cover(line.chargeId, line.cents);
      }
      const ledgerTransactionId = idOf(500 + rows.indexOf(row));
      row.lines = lines;
      row.decision = { kind: "APPROVED", decidedAt, decidedBy: SESSION_ACCOUNT, ledgerTransactionId };
      // The entry is dated the day of the approval in Honduras, as the server does.
      const today = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Tegucigalpa", year: "numeric", month: "2-digit", day: "2-digit" }).format(dependencies.now());
      dependencies.post(row.fromStudentId, row.toStudentId, row.cents, today, ledgerTransactionId);
    } else {
      row.decision = { kind: "REJECTED", decidedAt, decidedBy: SESSION_ACCOUNT, reason: (reason as string).trim() };
    }
    const response = { status: 200, body: bodyOf(row), contentType: "application/json" };
    done.set(key, { fingerprint, response });
    dependencies.record(kind === "approve" ? "approve-credit-transfer" : "reject-credit-transfer", row.id, key);
    return wrap(response);
  }

  return {
    handle(request) {
      const { method, path } = request;
      if (TRANSFER_PATH_PATTERNS.siblings.test(path)) return method === "GET" ? siblings(request) : undefined;
      if (TRANSFER_PATH_PATTERNS.transfers.test(path)) {
        if (method === "GET") return list(request);
        if (method === "POST") return requestTransfer(request);
        return undefined;
      }
      const approving = TRANSFER_PATH_PATTERNS.approve.exec(path);
      if (method === "POST" && approving !== null) return decide(decodeURIComponent(approving[1] ?? ""), "approve", request);
      const rejecting = TRANSFER_PATH_PATTERNS.reject.exec(path);
      if (method === "POST" && rejecting !== null) return decide(decodeURIComponent(rejecting[1] ?? ""), "reject", request);
      const detail = TRANSFER_PATH_PATTERNS.transfer.exec(path);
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
      rows.push(row);
    },
    transfers: () => rows,
  };
}
