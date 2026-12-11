import { describe, expect, it } from "vitest";
import { createCashboxModel, DEFAULT_CASHBOX } from "./cashbox-model.ts";
import { createChargeVoidModel, DEFAULT_CHARGE_VOID, type ChargeVoidModel } from "./charge-void-model.ts";
import { createPaymentsModel, DEFAULT_PAYMENTS, FAILING_READS, paymentId, type PaymentsModel } from "./payments-model.ts";
import { createStatementModel, DEFAULT_STATEMENT, type StatementModel } from "./statement-model.ts";
import { createStudentsModel } from "./students-model.ts";
import { studentId } from "./students-seed.ts";

// The simulated credit balance: the credit is what the confirmed payments of the student left unallocated (a declared payment adds nothing), the preview and the
// application spread it over the open charges in the order of a registration, oldest payment first, all that fits; a request with nothing to apply is refused and
// writes nothing; the Idempotency-Key is required and kept per request; the ledger is not touched, so the statement is the same; the history is paged by the server.
const NOW = () => new Date("2026-11-20T18:00:00Z");
const BASE = "/api/v1/payments";
const CREDIT = `${BASE}/credit`;
const APPLICATIONS = `${BASE}/credit-applications`;
const STUDENT = studentId(1);
const OTHER_STUDENT = studentId(3);

interface Built {
  readonly payments: PaymentsModel;
  readonly charges: ChargeVoidModel;
  readonly statement: StatementModel;
}

function build(seed: "credit" | "none" = "credit", override: Partial<typeof DEFAULT_PAYMENTS> = {}): Built {
  const students = createStudentsModel();
  const charges = createChargeVoidModel(DEFAULT_CHARGE_VOID, { students }, NOW);
  const statement = createStatementModel(DEFAULT_STATEMENT, { students }, NOW);
  const cashbox = createCashboxModel({ ...DEFAULT_CASHBOX }, NOW);
  const payments = createPaymentsModel({ ...DEFAULT_PAYMENTS, seed, ...override }, { students, charges, statement, cashbox }, NOW);
  return { payments, charges, statement };
}

const send = (target: PaymentsModel, method: "GET" | "POST", path: string, body?: unknown, key: string | null = "key-1", query = "") =>
  target.handle({ method, path, query: new URLSearchParams(query), body, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => (response?.body as { type: string }).type.split("/").at(-1) ?? "";
const APPLY = { studentId: STUDENT, currency: "HNL" };

interface Line {
  paymentId: string;
  chargeId: string;
  amount: { amount: string; currency: string };
}
interface CreditBody {
  studentId: string;
  credits: { currency: string; available: { amount: string }; applicable: { amount: string }; remaining: { amount: string }; preview: Line[] }[];
}
interface ApplicationBody {
  id: string;
  studentId: string;
  amount: { amount: string; currency: string };
  lines: Line[];
}
interface PaymentBody {
  unallocated: { amount: string };
  allocations: { chargeId: string; amount: { amount: string } }[];
}
interface Page<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

describe("the credit of a student in the simulated API", () => {
  it("lists the credit of the confirmed payments only, with the charges that would receive it in the order of a registration", () => {
    const { payments } = build();

    const response = send(payments, "GET", CREDIT, undefined, null, `studentId=${STUDENT}`);

    expect(response?.status).toBe(200);
    const body = response?.body as CreditBody;
    expect(body.credits).toHaveLength(1);
    const [credit] = body.credits;
    expect(credit?.currency).toBe("HNL");
    expect(credit?.available.amount).toBe("2000.00");
    expect(credit?.applicable.amount).toBe("2000.00");
    expect(credit?.remaining.amount).toBe("0.00");
    expect(credit?.preview.map((line) => line.amount.amount)).toEqual(["1150.00", "850.00"]);
    expect(new Set(credit?.preview.map((line) => line.paymentId))).toEqual(new Set([paymentId(5)]));
  });

  it("lists no credit for a student whose payments left nothing over, and answers 404 for a student that does not exist", () => {
    const { payments } = build("none");

    expect((send(payments, "GET", CREDIT, undefined, null, `studentId=${OTHER_STUDENT}`)?.body as CreditBody).credits).toEqual([]);
    expect(send(payments, "GET", CREDIT, undefined, null, "studentId=00000000-0000-4000-8000-00000000dead")?.status).toBe(404);
  });

  it("applies the credit: answers 201 with the pairs, leaves no credit, covers the charges, shows the allocations on the payment, and does not touch the statement", () => {
    const { payments, charges, statement } = build();
    const statementPath = `/api/v1/charges/students/${STUDENT}/statement`;
    const before = statement.handle({ method: "GET", path: statementPath, query: new URLSearchParams() });
    const firstOpen = charges.payable(STUDENT)[0];

    const response = send(payments, "POST", APPLICATIONS, APPLY);

    expect(response?.status).toBe(201);
    const body = response?.body as ApplicationBody;
    expect(body.amount.amount).toBe("2000.00");
    expect(body.lines.map((line) => line.amount.amount)).toEqual(["1150.00", "850.00"]);
    expect((send(payments, "GET", CREDIT, undefined, null, `studentId=${STUDENT}`)?.body as CreditBody).credits).toEqual([]);
    expect(charges.payable(STUDENT).find((charge) => charge.id === firstOpen?.id)).toBeUndefined();
    const payment = send(payments, "GET", `${BASE}/${paymentId(5)}`, undefined, null)?.body as PaymentBody;
    expect(payment.unallocated.amount).toBe("0.00");
    expect(payment.allocations.map((allocation) => allocation.amount.amount)).toEqual(["1150.00", "850.00"]);
    expect(statement.handle({ method: "GET", path: statementPath, query: new URLSearchParams() })?.body).toEqual(before?.body);
    expect(payments.writes().map((write) => write.operation)).toEqual(["apply-credit"]);
  });

  it("answers the same application to the same key and body, writes once, and refuses the same key with another body", () => {
    const { payments } = build();

    const first = send(payments, "POST", APPLICATIONS, APPLY, "same");
    const second = send(payments, "POST", APPLICATIONS, APPLY, "same");
    const other = send(payments, "POST", APPLICATIONS, { ...APPLY, currency: "USD" }, "same");

    expect(second?.body).toEqual(first?.body);
    expect(payments.creditApplications()).toHaveLength(1);
    expect(other?.status).toBe(422);
    expect(code(other)).toBe("idempotency-payload-mismatch");
  });

  it("refuses with nothing-to-apply, and writes nothing, when the credit is already applied, when the currency has none, and when the student has none", () => {
    const { payments } = build();
    send(payments, "POST", APPLICATIONS, APPLY, "first");

    const again = send(payments, "POST", APPLICATIONS, APPLY, "second");
    const usd = send(payments, "POST", APPLICATIONS, { ...APPLY, currency: "USD" }, "third");
    const nobody = send(build("none").payments, "POST", APPLICATIONS, { studentId: OTHER_STUDENT, currency: "HNL" }, "fourth");

    for (const refused of [again, usd, nobody]) {
      expect(refused?.status).toBe(422);
      expect(code(refused)).toBe("nothing-to-apply");
    }
    expect(payments.creditApplications()).toHaveLength(1);
  });

  it("requires the Idempotency-Key, validates the body, answers 404 for an unknown student and 403 without the permission", () => {
    const { payments } = build();

    expect(code(send(payments, "POST", APPLICATIONS, APPLY, null))).toBe("idempotency-key-missing");
    const invalid = send(payments, "POST", APPLICATIONS, { studentId: "not-a-uuid", currency: "EUR" });
    expect(invalid?.status).toBe(400);
    expect((invalid?.body as { errors: { field: string }[] }).errors.map((error) => error.field)).toEqual(["studentId", "currency"]);
    expect(send(payments, "POST", APPLICATIONS, { studentId: "00000000-0000-4000-8000-00000000dead", currency: "HNL" })?.status).toBe(404);
    const forbidden = build("credit", { access: "forbidden" }).payments;
    expect(send(forbidden, "POST", APPLICATIONS, APPLY)?.status).toBe(403);
    expect(send(forbidden, "GET", CREDIT, undefined, null, `studentId=${STUDENT}`)?.status).toBe(403);
    expect(payments.creditApplications()).toHaveLength(0);
  });

  it("lists the applications of the student paged and ordered by the server, newest first, and validates the paging", () => {
    const { payments } = build();
    send(payments, "POST", APPLICATIONS, APPLY);

    const page = send(payments, "GET", APPLICATIONS, undefined, null, `studentId=${STUDENT}&page=0&size=1`)?.body as Page<ApplicationBody>;
    const empty = send(payments, "GET", APPLICATIONS, undefined, null, `studentId=${OTHER_STUDENT}`)?.body as Page<ApplicationBody>;

    expect(page.total).toBe(1);
    expect(page.size).toBe(1);
    expect(page.items[0]?.lines).toHaveLength(2);
    expect(empty.items).toEqual([]);
    expect(empty.total).toBe(0);
    expect(send(payments, "GET", APPLICATIONS, undefined, null, `studentId=${STUDENT}&page=-1&size=500&sort=nope`)?.status).toBe(400);
    expect(send(payments, "GET", APPLICATIONS, undefined, null, "")?.status).toBe(400);
  });

  it("does not take the credit paths for the detail of a payment, and fails its reads first when the scenario says so", () => {
    const { payments } = build("credit", { reads: "failing-first" });

    for (let attempt = 0; attempt < FAILING_READS; attempt += 1) {
      expect(send(payments, "GET", CREDIT, undefined, null, `studentId=${STUDENT}`)?.status).toBe(500);
    }
    expect(send(payments, "GET", CREDIT, undefined, null, `studentId=${STUDENT}`)?.status).toBe(200);
    expect(send(payments, "GET", `${BASE}/credit-applications-x`, undefined, null)?.status).toBe(404);
  });
});
