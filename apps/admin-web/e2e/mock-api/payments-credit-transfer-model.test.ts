import { describe, expect, it } from "vitest";
import { createCashboxModel, DEFAULT_CASHBOX } from "./cashbox-model.ts";
import { createChargeVoidModel, DEFAULT_CHARGE_VOID, type ChargeVoidModel } from "./charge-void-model.ts";
import { createPaymentsModel, DEFAULT_PAYMENTS, FAILING_READS, ME, type PaymentsModel } from "./payments-model.ts";
import { transferId } from "./payments-credit-transfer-model.ts";
import { createStatementModel, DEFAULT_STATEMENT, type StatementModel } from "./statement-model.ts";
import { createStudentsModel } from "./students-model.ts";
import { studentId } from "./students-seed.ts";

// The simulated transfer of credit to a sibling: siblings share a surname, a request is born pending and writes nothing else, it is refused when the student is no
// sibling or the amount is above the credit or the debt, another person approves it (the payments of the giver are spread over the open charges of the sibling, both
// statements get their line) or rejects it with a reason, the person who asked cannot decide it, it expires after 72 hours, the Idempotency-Key is required and
// kept per request, and the list is paged and filtered by the server.
const START = new Date("2026-11-20T18:00:00Z");
const BASE = "/api/v1/payments/credit-transfers";
const FROM = studentId(1);
const TO = studentId(2);
const STRANGER = studentId(3);
const REASON = "El hermano tiene una deuda abierta y la familia lo pidió.";
const REQUEST = { fromStudentId: FROM, toStudentId: TO, amount: { amount: "300.00", currency: "HNL" }, reason: REASON };
const SEEDED = transferId(1);

interface Built {
  readonly payments: PaymentsModel;
  readonly charges: ChargeVoidModel;
  readonly statement: StatementModel;
  readonly advance: (hours: number) => void;
}

function build(seed: "credit-transfer" | "credit" = "credit-transfer", override: Partial<typeof DEFAULT_PAYMENTS> = {}): Built {
  let current = START.getTime();
  const now = () => new Date(current);
  const students = createStudentsModel();
  const charges = createChargeVoidModel(DEFAULT_CHARGE_VOID, { students }, now);
  const statement = createStatementModel(DEFAULT_STATEMENT, { students }, now);
  const cashbox = createCashboxModel({ ...DEFAULT_CASHBOX }, now);
  const payments = createPaymentsModel({ ...DEFAULT_PAYMENTS, seed, ...override }, { students, charges, statement, cashbox }, now);
  return {
    payments,
    charges,
    statement,
    advance: (hours) => {
      current += hours * 3_600_000;
    },
  };
}

const send = (target: PaymentsModel, method: "GET" | "POST", path: string, body?: unknown, key: string | null = "key-1", query = "") =>
  target.handle({ method, path, query: new URLSearchParams(query), body, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => (response?.body as { type: string }).type.split("/").at(-1) ?? "";

interface TransferBody {
  id: string;
  status: string;
  requestedBy: string;
  amount: { amount: string };
  fromStudentCode?: string;
  toStudentCode?: string;
  decision?: { kind: string; reason?: string };
  lines: { amount: { amount: string } }[];
}
interface Page<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

describe("the siblings in the simulated API", () => {
  it("lists the students that share the surname with what each owes in lempiras", () => {
    const { payments, charges } = build();

    const response = send(payments, "GET", `${BASE}/siblings`, undefined, null, `studentId=${FROM}`);

    expect(response?.status).toBe(200);
    const body = response?.body as { studentId: string; siblings: { studentId: string; studentCode: string; debts: { currency: string; owed: { amount: string } }[] }[] };
    expect(body.studentId).toBe(FROM);
    expect(body.siblings.map((sibling) => sibling.studentId)).toEqual([TO]);
    const owed = charges.payable(TO).reduce((sum, charge) => sum + charge.outstandingCents, 0);
    expect(body.siblings[0]?.debts).toEqual([{ currency: "HNL", owed: { amount: `${String(Math.floor(owed / 100))}.${String(owed % 100).padStart(2, "0")}`, currency: "HNL" } }]);
  });

  it("answers 404 for a student that does not exist and 400 without one", () => {
    const { payments } = build();

    expect(send(payments, "GET", `${BASE}/siblings`, undefined, null, "studentId=00000000-0000-4000-8000-00000000dead")?.status).toBe(404);
    expect(send(payments, "GET", `${BASE}/siblings`, undefined, null)?.status).toBe(400);
  });
});

describe("the requests to transfer credit in the simulated API", () => {
  it("makes a pending request that writes nothing else: the credit and the charges are the same", () => {
    const { payments, charges } = build();
    const before = charges.payable(TO).map((charge) => charge.outstandingCents);

    const response = send(payments, "POST", BASE, REQUEST);

    expect(response?.status).toBe(201);
    const body = response?.body as TransferBody;
    expect(body.status).toBe("PENDING");
    expect(body.requestedBy).toBe(ME);
    expect(body.amount.amount).toBe("300.00");
    expect(body.fromStudentCode).toBe("E-000001");
    expect(body.lines).toEqual([]);
    expect(charges.payable(TO).map((charge) => charge.outstandingCents)).toEqual(before);
    expect(payments.writes().map((write) => write.operation)).toEqual(["request-credit-transfer"]);
    expect(payments.creditTransfers()).toHaveLength(2);
  });

  it("is refused for a student that is no sibling and for an amount above the credit, and writes nothing", () => {
    const { payments } = build();

    const stranger = send(payments, "POST", BASE, { ...REQUEST, toStudentId: STRANGER });
    const above = send(payments, "POST", BASE, { ...REQUEST, amount: { amount: "2000.01", currency: "HNL" } }, "key-2");

    expect([stranger?.status, code(stranger)]).toEqual([422, "not-a-sibling"]);
    expect([above?.status, code(above)]).toEqual([422, "transfer-exceeds-available"]);
    expect(payments.writes()).toEqual([]);
  });

  it("refuses a request without the Idempotency-Key, with an amount that is not one, with a zero, and with a short reason", () => {
    const { payments } = build();

    expect(code(send(payments, "POST", BASE, REQUEST, null))).toBe("idempotency-key-missing");
    const response = send(payments, "POST", BASE, { ...REQUEST, amount: { amount: "12.345", currency: "HNL" }, reason: "corto" });
    expect(response?.status).toBe(400);
    expect((response?.body as { errors: { field: string; reason: string }[] }).errors).toEqual([
      { field: "amount.amount", reason: "pattern" },
      { field: "reason", reason: "size" },
    ]);
    expect((send(payments, "POST", BASE, { ...REQUEST, amount: { amount: "0.00", currency: "HNL" } }, "key-3")?.body as { errors: unknown[] }).errors).toEqual([{ field: "amount.amount", reason: "positive" }]);
  });

  it("answers the same request twice with the same key as one, and another body with it is 422", () => {
    const { payments } = build();

    const first = send(payments, "POST", BASE, REQUEST);
    const second = send(payments, "POST", BASE, REQUEST);
    const other = send(payments, "POST", BASE, { ...REQUEST, amount: { amount: "100.00", currency: "HNL" } });

    expect((second?.body as TransferBody).id).toBe((first?.body as TransferBody).id);
    expect([other?.status, code(other)]).toEqual([422, "idempotency-payload-mismatch"]);
    expect(payments.creditTransfers()).toHaveLength(2);
  });

  it("lists the transfers the student gives or receives, newest first, paged and filtered by the server", () => {
    const { payments } = build();
    send(payments, "POST", BASE, REQUEST);

    const given = send(payments, "GET", BASE, undefined, null, `studentId=${FROM}`)?.body as Page<TransferBody>;
    const received = send(payments, "GET", BASE, undefined, null, `studentId=${TO}&size=1&page=1`)?.body as Page<TransferBody>;
    const pending = send(payments, "GET", BASE, undefined, null, `studentId=${FROM}&status=APPROVED`)?.body as Page<TransferBody>;

    expect(given.items.map((item) => item.requestedBy)).toEqual([ME, expect.any(String)]);
    expect(given.total).toBe(2);
    expect([received.items.length, received.total, received.page, received.size]).toEqual([1, 2, 1, 1]);
    expect(pending.items).toEqual([]);
    expect(send(payments, "GET", BASE, undefined, null, `studentId=${FROM}&size=500`)?.status).toBe(400);
    expect(send(payments, "GET", BASE, undefined, null, `studentId=${FROM}&status=OTHER`)?.status).toBe(400);
    expect(send(payments, "GET", BASE, undefined, null)?.status).toBe(400);
    expect(send(payments, "GET", BASE, undefined, null, "studentId=00000000-0000-4000-8000-00000000dead")?.status).toBe(404);
  });
});

describe("the decision on a request in the simulated API", () => {
  it("approves a request of another person: the credit falls, the charges of the sibling are covered in order, both statements get the line and the pairs are on the answer", () => {
    const { payments, charges, statement } = build();
    const first = charges.payable(TO)[0];

    const response = send(payments, "POST", `${BASE}/${SEEDED}/approve`);

    expect(response?.status).toBe(200);
    const body = response?.body as TransferBody;
    expect(body.status).toBe("APPROVED");
    expect(body.decision?.kind).toBe("APPROVED");
    expect(body.lines.map((line) => line.amount.amount)).toEqual(["300.00"]);
    expect(charges.payable(TO)[0]?.outstandingCents).toBe((first?.outstandingCents ?? 0) - 30_000);
    const credit = send(payments, "GET", "/api/v1/payments/credit", undefined, null, `studentId=${FROM}`)?.body as { credits: { available: { amount: string } }[] };
    expect(credit.credits[0]?.available.amount).toBe("1700.00");
    for (const student of [FROM, TO]) {
      const lines = (statement.handle({ method: "GET", path: `/api/v1/charges/students/${student}/statement`, query: new URLSearchParams() })?.body as { sections: { lines: { kind: string }[] }[] }).sections.flatMap((section) => section.lines);
      expect(lines.map((line) => line.kind)).toContain("CREDIT_TRANSFER");
    }
    expect(payments.writes().map((write) => write.operation)).toEqual(["approve-credit-transfer"]);
  });

  it("repeats the same answer for the same key and refuses another body with it", () => {
    const { payments } = build();

    const first = send(payments, "POST", `${BASE}/${SEEDED}/approve`);
    const again = send(payments, "POST", `${BASE}/${SEEDED}/approve`);
    const other = send(payments, "POST", `${BASE}/${SEEDED}/reject`, { reason: REASON });

    expect(again?.body).toEqual(first?.body);
    expect([other?.status, code(other)]).toEqual([422, "idempotency-payload-mismatch"]);
    expect(payments.writes()).toHaveLength(1);
  });

  it("refuses the person who made the request, and a request already decided", () => {
    const { payments } = build();
    const own = (send(payments, "POST", BASE, REQUEST)?.body as TransferBody).id;

    const self = send(payments, "POST", `${BASE}/${own}/approve`, undefined, "key-2");
    send(payments, "POST", `${BASE}/${SEEDED}/approve`, undefined, "key-3");
    const decided = send(payments, "POST", `${BASE}/${SEEDED}/reject`, { reason: REASON }, "key-4");

    expect([self?.status, code(self)]).toEqual([403, "self-approval-forbidden"]);
    expect([decided?.status, code(decided)]).toEqual([409, "credit-transfer-already-decided"]);
  });

  it("rejects with a reason and leaves the credit and the charges as they were", () => {
    const { payments, charges } = build();
    const before = charges.payable(TO).map((charge) => charge.outstandingCents);

    const short = send(payments, "POST", `${BASE}/${SEEDED}/reject`, { reason: "corto" });
    const response = send(payments, "POST", `${BASE}/${SEEDED}/reject`, { reason: ` ${REASON} ` }, "key-2");

    expect(short?.status).toBe(400);
    expect((response?.body as TransferBody).status).toBe("REJECTED");
    expect((response?.body as TransferBody).decision?.reason).toBe(REASON);
    expect(charges.payable(TO).map((charge) => charge.outstandingCents)).toEqual(before);
    expect(payments.writes().map((write) => write.operation)).toEqual(["reject-credit-transfer"]);
  });

  it("expires a request after 72 hours: it is listed as EXPIRED and cannot be decided", () => {
    const { payments, advance } = build();
    advance(73);

    const listed = send(payments, "GET", BASE, undefined, null, `studentId=${FROM}`)?.body as Page<TransferBody>;
    const response = send(payments, "POST", `${BASE}/${SEEDED}/approve`);

    expect(listed.items[0]?.status).toBe("EXPIRED");
    expect([response?.status, code(response)]).toEqual([409, "approval-expired"]);
  });

  it("judges the amount again at the approval: credit applied meanwhile makes it 422", () => {
    const { payments } = build();
    send(payments, "POST", "/api/v1/payments/credit-applications", { studentId: FROM, currency: "HNL" }, "apply-1");

    const response = send(payments, "POST", `${BASE}/${SEEDED}/approve`);

    expect([response?.status, code(response)]).toEqual([422, "transfer-exceeds-available"]);
  });

  it("answers 404 for a request that does not exist", () => {
    const { payments } = build();

    expect(send(payments, "GET", `${BASE}/00000000-0000-4000-8000-00000000dead`, undefined, null)?.status).toBe(404);
    expect(send(payments, "POST", `${BASE}/00000000-0000-4000-8000-00000000dead/approve`)?.status).toBe(404);
    expect((send(payments, "GET", `${BASE}/${SEEDED}`, undefined, null)?.body as TransferBody).id).toBe(SEEDED);
  });
});

describe("the access and the failures of the transfers in the simulated API", () => {
  it("answers 403 to everything when the person lacks the permission", () => {
    const { payments } = build("credit-transfer", { access: "forbidden" });

    expect(send(payments, "GET", `${BASE}/siblings`, undefined, null, `studentId=${FROM}`)?.status).toBe(403);
    expect(send(payments, "GET", BASE, undefined, null, `studentId=${FROM}`)?.status).toBe(403);
    expect(send(payments, "POST", BASE, REQUEST)?.status).toBe(403);
    expect(send(payments, "POST", `${BASE}/${SEEDED}/approve`)?.status).toBe(403);
  });

  it("fails the first reads and then recovers", () => {
    const { payments } = build("credit-transfer", { reads: "failing-first" });

    for (let read = 0; read < FAILING_READS; read += 1) expect(send(payments, "GET", BASE, undefined, null, `studentId=${FROM}`)?.status).toBe(500);
    expect(send(payments, "GET", BASE, undefined, null, `studentId=${FROM}`)?.status).toBe(200);
  });

  it("leaves the paths of the credit and of the payments to their own models", () => {
    const { payments } = build();

    expect(send(payments, "GET", "/api/v1/payments/credit", undefined, null, `studentId=${FROM}`)?.status).toBe(200);
    // Anything else below `/payments` is the detail of a payment, which does not exist.
    expect(send(payments, "GET", "/api/v1/payments/credit-transfers-other", undefined, null)?.status).toBe(404);
  });
});
