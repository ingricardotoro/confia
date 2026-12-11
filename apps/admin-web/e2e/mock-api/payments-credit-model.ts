import {
  creditApplication,
  creditApplicationPage,
  creditLine,
  currencyCredit,
  problem,
  studentCreditRecord,
  type ContractResponse,
} from "../../src/test/contract-responses.ts";
import type { ChargeVoidModel } from "./charge-void-model.ts";
import { SESSION_ACCOUNT, type ModelResponse } from "./session-model.ts";

/**
 * The credit balance of a student in the simulated API (payments-credit-apply cut): the three operations below `/api/v1/payments` that read the credit,
 * apply it and list the applications. It is a thin simulation of the published shape and of only the rules a journey needs, in integer cents for one
 * scenario: the credit is what the confirmed payments of the student left unallocated (a declared, rejected or reversed payment contributes nothing); the
 * payments contribute oldest first (reception date, then registration, then id) and each is spread over the open charges in the order of a registration
 * (the charges in force, oldest due date first, never over what a charge still owes); a payment never goes twice to the same charge; all the credit that fits
 * is applied, and a request with nothing to apply (no credit, no open charge, or a currency with no credit) is 422 `nothing-to-apply` and writes nothing;
 * the `Idempotency-Key` is required, the same key and body answer the same application and another body is 422 `idempotency-payload-mismatch`; the history
 * is paged and ordered by the server, newest first. The application writes no ledger entry: the credit is already the negative receivable of the student,
 * so the statement does not change. Every figure is the SIMULATED SERVER's, in cents: the page under test does none. The real rules, and their limits
 * (locks, concurrency, the database), are tested in the backend.
 */
export const CREDIT_PATH_PATTERNS = {
  credit: /^\/api\/v1\/payments\/credit$/,
  applications: /^\/api\/v1\/payments\/credit-applications$/,
} as const;

const DEFAULT_SIZE = 50;
const MAX_SIZE = 200;
const SORT_FIELDS = ["appliedAt", "amount"] as const;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const TRACE_ID = "01J8Z4K2QF9P0X";

/** The part of an allocation of a payment that the credit adds to or reads. */
export interface CreditAllocation {
  readonly chargeId: string;
  readonly conceptCode: string;
  readonly conceptName: string;
  readonly periodLabel: string;
  readonly dueOn: string;
  readonly cents: number;
}

/** The part of a payment of the payments model that the credit reads and writes: the model keeps its state, this one only lends the view of it. */
export interface CreditPayment {
  readonly id: string;
  readonly studentId: string;
  readonly status: "declared" | "confirmed" | "rejected" | "reversed";
  readonly receivedOn: string;
  readonly registeredAt: string;
  allocations: CreditAllocation[];
  unallocatedCents: number;
}

export interface CreditRequest {
  readonly method: string;
  readonly path: string;
  readonly query: URLSearchParams;
  readonly body?: unknown;
  readonly headers: { readonly "idempotency-key": string | undefined };
}

/** One application the simulator kept, in cents. */
export interface CreditApplicationRow {
  readonly id: string;
  readonly studentId: string;
  readonly cents: number;
  readonly appliedAt: string;
  readonly lines: readonly CreditLineRow[];
}

interface CreditLineRow {
  readonly paymentId: string;
  readonly chargeId: string;
  readonly conceptCode: string;
  readonly conceptName: string;
  readonly periodLabel: string;
  readonly dueOn: string;
  readonly cents: number;
}

export interface CreditModel {
  /** The answer to a request of the cut, or `undefined` when the path is not one of its operations. */
  handle(request: CreditRequest): ModelResponse | undefined;
  /** The applications that took effect, in order. */
  applications(): readonly CreditApplicationRow[];
}

export interface CreditDependencies {
  readonly payments: () => readonly CreditPayment[];
  readonly charges: Pick<ChargeVoidModel, "payable" | "cover">;
  readonly studentKnown: (studentId: string) => boolean;
  readonly access: "allowed" | "forbidden";
  /** The failure the reads of the scenario have first (`failing-first`), when it is time for one. */
  readonly readFailure: () => ModelResponse | undefined;
  readonly now: () => Date;
  /** Tells the payments model a write took effect, so its journal lists it in order with the rest. */
  readonly record: (idempotencyKey: string) => void;
}

const wrap = (response: ContractResponse): ModelResponse => ({ ...response, headers: {}, setCookies: [] });
const failure = (code: Parameters<typeof problem>[0], status: number, options: Parameters<typeof problem>[2] = {}): ModelResponse => wrap(problem(code, status, options));
const invalid = (errors: { field: string; reason: string }[]): ModelResponse => failure("validation-failed", 400, { errors });
const amountOf = (cents: number): { amount: string; currency: string } => ({ amount: `${String(Math.floor(cents / 100))}.${String(cents % 100).padStart(2, "0")}`, currency: "HNL" });

const byOldest = (a: CreditPayment, b: CreditPayment): number =>
  a.receivedOn.localeCompare(b.receivedOn) || a.registeredAt.localeCompare(b.registeredAt) || a.id.localeCompare(b.id);

export function createCreditModel(dependencies: CreditDependencies): CreditModel {
  const rows: CreditApplicationRow[] = [];
  const done = new Map<string, { readonly fingerprint: string; readonly response: ContractResponse }>();
  let counter = 0;

  /** The plan of the moment: what each confirmed payment with credit would give to which charge, and the credit it holds. Nothing is written. */
  function plan(studentId: string): { readonly availableCents: number; readonly lines: readonly CreditLineRow[] } {
    const contributing = dependencies.payments().filter((payment) => payment.studentId === studentId && payment.status === "confirmed" && payment.unallocatedCents > 0).sort(byOldest);
    const open = dependencies.charges.payable(studentId).map((charge) => ({ ...charge, left: charge.outstandingCents }));
    const lines: CreditLineRow[] = [];
    for (const payment of contributing) {
      let left = payment.unallocatedCents;
      for (const charge of open) {
        if (left <= 0) break;
        // The database keeps one allocation per payment and charge, so a pair that already exists is skipped.
        if (charge.left <= 0 || payment.allocations.some((allocation) => allocation.chargeId === charge.id)) continue;
        const take = Math.min(left, charge.left);
        lines.push({ paymentId: payment.id, chargeId: charge.id, conceptCode: charge.conceptCode, conceptName: charge.conceptName, periodLabel: charge.periodLabel, dueOn: charge.dueOn, cents: take });
        charge.left -= take;
        left -= take;
      }
    }
    return { availableCents: contributing.reduce((sum, payment) => sum + payment.unallocatedCents, 0), lines };
  }

  const lineBody = (line: CreditLineRow) =>
    creditLine({ paymentId: line.paymentId, chargeId: line.chargeId, conceptCode: line.conceptCode, conceptName: line.conceptName, periodLabel: line.periodLabel, dueOn: line.dueOn, amount: amountOf(line.cents) });

  const applicationBody = (row: CreditApplicationRow) =>
    creditApplication({ id: row.id, studentId: row.studentId, amount: amountOf(row.cents), appliedAt: row.appliedAt, appliedBy: SESSION_ACCOUNT, lines: row.lines.map(lineBody) });

  function read(request: CreditRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const failed = dependencies.readFailure();
    if (failed !== undefined) return failed;
    const studentId = request.query.get("studentId");
    if (studentId === null || !UUID.test(studentId)) return invalid([{ field: "studentId", reason: studentId === null ? "required" : "invalid" }]);
    if (!dependencies.studentKnown(studentId)) return failure("resource-not-found", 404);
    const { availableCents, lines } = plan(studentId);
    if (availableCents <= 0) return wrap(studentCreditRecord([], studentId));
    const applicableCents = lines.reduce((sum, line) => sum + line.cents, 0);
    return wrap(
      studentCreditRecord(
        [currencyCredit({ available: amountOf(availableCents), applicable: amountOf(applicableCents), remaining: amountOf(availableCents - applicableCents), preview: lines.map(lineBody) })],
        studentId,
      ),
    );
  }

  function list(request: CreditRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const failed = dependencies.readFailure();
    if (failed !== undefined) return failed;
    const { query } = request;
    const errors: { field: string; reason: string }[] = [];
    const studentId = query.get("studentId");
    if (studentId === null || !UUID.test(studentId)) errors.push({ field: "studentId", reason: studentId === null ? "required" : "invalid" });
    const [field = "appliedAt", direction = "desc"] = (query.get("sort") ?? "appliedAt,desc").split(",");
    if (!(SORT_FIELDS as readonly string[]).includes(field) || (direction !== "asc" && direction !== "desc")) errors.push({ field: "sort", reason: "invalid" });
    const page = Number(query.get("page") ?? "0");
    const size = Number(query.get("size") ?? String(DEFAULT_SIZE));
    if (!Number.isInteger(page) || page < 0) errors.push({ field: "page", reason: "invalid" });
    if (!Number.isInteger(size) || size < 1 || size > MAX_SIZE) errors.push({ field: "size", reason: "invalid" });
    if (errors.length > 0 || studentId === null) return invalid(errors);
    if (!dependencies.studentKnown(studentId)) return failure("resource-not-found", 404);

    const key = (row: CreditApplicationRow): string | number => (field === "amount" ? row.cents : row.appliedAt);
    const ordered = rows
      .filter((row) => row.studentId === studentId)
      .sort((a, b) => {
        const left = key(a);
        const right = key(b);
        const order = left < right ? -1 : left > right ? 1 : 0;
        return direction === "desc" ? -order : order;
      });
    return wrap(creditApplicationPage(ordered.slice(page * size, (page + 1) * size).map(applicationBody), { page, size, total: ordered.length }));
  }

  function apply(request: CreditRequest): ModelResponse {
    if (dependencies.access === "forbidden") return failure("forbidden", 403);
    const key = request.headers["idempotency-key"];
    if (key === undefined || key === "") return failure("idempotency-key-missing", 400);
    const body: unknown = request.body;
    const { studentId, currency } = (typeof body === "object" && body !== null ? body : {}) as { studentId?: unknown; currency?: unknown };
    const errors: { field: string; reason: string }[] = [];
    if (typeof studentId !== "string" || !UUID.test(studentId)) errors.push({ field: "studentId", reason: studentId === undefined ? "required" : "invalid" });
    if (currency !== "HNL" && currency !== "USD") errors.push({ field: "currency", reason: currency === undefined ? "required" : "invalid" });
    if (errors.length > 0 || typeof studentId !== "string" || typeof currency !== "string") return invalid(errors);
    if (!dependencies.studentKnown(studentId)) return failure("resource-not-found", 404);

    const fingerprint = JSON.stringify(["apply-credit", SESSION_ACCOUNT, studentId, currency]);
    const previous = done.get(key);
    if (previous !== undefined) return previous.fingerprint === fingerprint ? wrap(previous.response) : failure("idempotency-payload-mismatch", 422);

    // The simulated institution holds lempiras only: another currency has no credit.
    const { lines } = currency === "HNL" ? plan(studentId) : { lines: [] as readonly CreditLineRow[] };
    if (lines.length === 0) return failure("nothing-to-apply", 422, { traceId: TRACE_ID });

    for (const line of lines) {
      const payment = dependencies.payments().find((candidate) => candidate.id === line.paymentId) as CreditPayment;
      payment.allocations = [
        ...payment.allocations,
        { chargeId: line.chargeId, conceptCode: line.conceptCode, conceptName: line.conceptName, periodLabel: line.periodLabel, dueOn: line.dueOn, cents: line.cents },
      ];
      payment.unallocatedCents -= line.cents;
      dependencies.charges.cover(line.chargeId, line.cents);
    }
    counter += 1;
    const row: CreditApplicationRow = {
      id: `00000000-0000-4000-8000-${String(700_000 + counter).padStart(12, "0")}`,
      studentId,
      cents: lines.reduce((sum, line) => sum + line.cents, 0),
      appliedAt: dependencies.now().toISOString(),
      lines,
    };
    rows.push(row);
    const response = { status: 201, body: applicationBody(row), contentType: "application/json" };
    done.set(key, { fingerprint, response });
    dependencies.record(key);
    return wrap(response);
  }

  return {
    handle(request) {
      const { method, path } = request;
      if (CREDIT_PATH_PATTERNS.credit.test(path)) return method === "GET" ? read(request) : undefined;
      if (CREDIT_PATH_PATTERNS.applications.test(path)) {
        if (method === "GET") return list(request);
        if (method === "POST") return apply(request);
      }
      return undefined;
    },
    applications: () => rows,
  };
}
