import { describe, expect, it } from "vitest";
import { createCashboxModel, DEFAULT_CASHBOX } from "./cashbox-model.ts";
import { createChargeVoidModel, DEFAULT_CHARGE_VOID } from "./charge-void-model.ts";
import { refundId } from "./payments-credit-refund-model.ts";
import { createPaymentsModel, DEFAULT_PAYMENTS, ME, type PaymentsModel } from "./payments-model.ts";
import { createStatementModel, DEFAULT_STATEMENT } from "./statement-model.ts";
import { createStudentsModel } from "./students-model.ts";
import { studentId } from "./students-seed.ts";

// The simulated refund of credit to a guardian: a request is born pending and writes nothing else, it is refused when the amount is above the credit, another
// person approves it (the amount is reserved, so the credit falls, and nothing is posted) or rejects it with a reason, the person who asked cannot decide it, it
// expires after 72 hours, an approved one is cancelled (the credit comes back) or delivered (cash needs the open cashbox of the person, a transfer a bank and a
// reference) and only then the statement gets its line, the Idempotency-Key is required and kept per request, and the list is paged and filtered by the server.
const START = new Date("2026-11-20T18:00:00Z");
const BASE = "/api/v1/payments/credit-refunds";
const STUDENT = studentId(1);
const GUARDIAN = "00000000-0000-4000-8000-000000009001";
const REASON = "La familia pidió que se devuelva el saldo a favor.";
const REQUEST = { studentId: STUDENT, guardianId: GUARDIAN, method: "CASH", amount: { amount: "300.00", currency: "HNL" }, reason: REASON };
const PENDING = refundId(1);
const APPROVED = refundId(2);

function build(seed: "credit-refund" | "credit" = "credit-refund", options: { readonly openCashbox?: boolean } = {}) {
  let current = START.getTime();
  const now = () => new Date(current);
  const students = createStudentsModel();
  const charges = createChargeVoidModel(DEFAULT_CHARGE_VOID, { students }, now);
  const statement = createStatementModel(DEFAULT_STATEMENT, { students }, now);
  const cashbox = createCashboxModel({ ...DEFAULT_CASHBOX, seed: options.openCashbox === true ? "mine-open" : DEFAULT_CASHBOX.seed }, now);
  const payments = createPaymentsModel({ ...DEFAULT_PAYMENTS, seed }, { students, charges, statement, cashbox }, now);
  return {
    payments,
    statement,
    advance: (hours: number) => {
      current += hours * 3_600_000;
    },
  };
}

const send = (target: PaymentsModel, method: "GET" | "POST", path: string, body?: unknown, key: string | null = "key-1", query = "") =>
  target.handle({ method, path, query: new URLSearchParams(query), body, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => (response?.body as { type: string }).type.split("/").at(-1) ?? "";
const available = (target: PaymentsModel): string => {
  const response = send(target, "GET", "/api/v1/payments/credit", undefined, null, `studentId=${STUDENT}`);
  return (response?.body as { credits: { available: { amount: string } }[] }).credits[0]?.available.amount ?? "0.00";
};

interface RefundBody {
  id: string;
  status: string;
  requestedBy: string;
  method: string;
  amount: { amount: string };
  studentCode?: string;
  decision?: { kind: string; reason?: string };
  cancellation?: { reason: string };
  delivery?: { bankName?: string; bankReference?: string };
  lines: { amount: { amount: string } }[];
}
interface Page<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

describe("the requests to refund credit in the simulated API", () => {
  it("makes a pending request that writes nothing else: the credit is the same", () => {
    const { payments } = build();
    const before = available(payments);

    const response = send(payments, "POST", BASE, REQUEST);

    expect(response?.status).toBe(201);
    const body = response?.body as RefundBody;
    expect(body.status).toBe("PENDING");
    expect(body.requestedBy).toBe(ME);
    expect(body.method).toBe("CASH");
    expect(body.amount.amount).toBe("300.00");
    expect(body.studentCode).toBe("E-000001");
    expect(body.lines).toEqual([]);
    expect(available(payments)).toBe(before);
    expect(payments.writes().map((write) => write.operation)).toEqual(["request-credit-refund"]);
    expect(payments.creditRefunds()).toHaveLength(3);
  });

  it("is refused for an amount above the credit, and writes nothing", () => {
    const { payments } = build();

    const response = send(payments, "POST", BASE, { ...REQUEST, amount: { amount: "999999.00", currency: "HNL" } });

    expect(response?.status).toBe(422);
    expect(code(response)).toBe("refund-exceeds-available");
    expect(payments.writes()).toEqual([]);
  });

  it("refuses a body that does not hold, naming each field", () => {
    const { payments } = build();

    const response = send(payments, "POST", BASE, { studentId: "x", method: "CHEQUE", amount: { amount: "12.345", currency: "HNL" }, reason: "corto" });

    expect(response?.status).toBe(400);
    const fields = ((response?.body as { errors: { field: string }[] }).errors).map((error) => error.field).sort();
    expect(fields).toEqual(["amount.amount", "guardianId", "method", "reason", "studentId"]);
  });

  it("requires the Idempotency-Key, answers the same key and body with the same request, and another body with a mismatch", () => {
    const { payments } = build();

    expect(code(send(payments, "POST", BASE, REQUEST, null))).toBe("idempotency-key-missing");
    const first = send(payments, "POST", BASE, REQUEST, "same");
    const again = send(payments, "POST", BASE, REQUEST, "same");
    const other = send(payments, "POST", BASE, { ...REQUEST, amount: { amount: "301.00", currency: "HNL" } }, "same");

    expect((again?.body as RefundBody).id).toBe((first?.body as RefundBody).id);
    expect(payments.creditRefunds()).toHaveLength(3);
    expect(other?.status).toBe(422);
    expect(code(other)).toBe("idempotency-payload-mismatch");
  });
});

describe("the decision on a refund in the simulated API", () => {
  it("approves a request of another person, reserves its amount so the credit falls, and posts nothing to the statement", () => {
    const { payments } = build();
    const before = available(payments);

    const response = send(payments, "POST", `${BASE}/${PENDING}/approve`);

    expect(response?.status).toBe(200);
    const body = response?.body as RefundBody;
    expect(body.status).toBe("APPROVED");
    expect(body.decision?.kind).toBe("APPROVED");
    expect(body.lines.length).toBeGreaterThan(0);
    expect(Number(before) - Number(available(payments))).toBe(300);
    expect(payments.writes().map((write) => write.operation)).toEqual(["approve-credit-refund"]);
  });

  it("rejects with a reason and leaves the credit as it was", () => {
    const { payments } = build();
    const before = available(payments);

    const response = send(payments, "POST", `${BASE}/${PENDING}/reject`, { reason: REASON });

    expect((response?.body as RefundBody).status).toBe("REJECTED");
    expect((response?.body as RefundBody).decision?.reason).toBe(REASON);
    expect(available(payments)).toBe(before);
    expect(send(payments, "POST", `${BASE}/${PENDING}/reject`, { reason: "corto" }, "key-2")?.status).toBe(400);
  });

  it("does not let the person who asked decide, and refuses a request decided before or expired", () => {
    const { payments, advance } = build();
    const mine = (send(payments, "POST", BASE, REQUEST, "mine")?.body as RefundBody).id;

    expect(code(send(payments, "POST", `${BASE}/${mine}/approve`, undefined, "k-1"))).toBe("self-approval-forbidden");
    send(payments, "POST", `${BASE}/${PENDING}/approve`, undefined, "k-2");
    expect(code(send(payments, "POST", `${BASE}/${PENDING}/reject`, { reason: REASON }, "k-3"))).toBe("credit-refund-already-decided");
    advance(73);
    expect(code(send(payments, "POST", `${BASE}/${mine}/reject`, { reason: REASON }, "k-4"))).toBe("approval-expired");
    expect(((send(payments, "GET", `${BASE}/${mine}`, undefined, null)?.body) as RefundBody).status).toBe("EXPIRED");
  });

  it("answers 404 for a request that does not exist", () => {
    const { payments } = build();

    expect(send(payments, "POST", `${BASE}/00000000-0000-4000-8000-00000000dead/approve`)?.status).toBe(404);
  });
});

describe("the cancellation and the delivery of a refund in the simulated API", () => {
  it("cancels an approved refund with a reason and gives the credit back, and says a pending one is not approved yet", () => {
    const { payments } = build();
    const before = available(payments);

    expect(code(send(payments, "POST", `${BASE}/${PENDING}/cancel`, { reason: REASON }, "k-0"))).toBe("credit-refund-not-approved");
    const response = send(payments, "POST", `${BASE}/${APPROVED}/cancel`, { reason: REASON }, "k-1");

    expect((response?.body as RefundBody).status).toBe("CANCELLED");
    expect((response?.body as RefundBody).cancellation?.reason).toBe(REASON);
    expect(Number(available(payments)) - Number(before)).toBe(100);
    expect(code(send(payments, "POST", `${BASE}/${APPROVED}/cancel`, { reason: REASON }, "k-2"))).toBe("credit-refund-already-decided");
  });

  it("refuses the delivery of cash without an open cashbox of the person, and delivers it with one: the statement gets its line", () => {
    const closed = build();
    expect(code(send(closed.payments, "POST", `${BASE}/${APPROVED}/deliver-cash`))).toBe("cash-session-not-open");

    const open = build("credit-refund", { openCashbox: true });
    const response = send(open.payments, "POST", `${BASE}/${APPROVED}/deliver-cash`);

    expect(response?.status).toBe(200);
    expect((response?.body as RefundBody).status).toBe("DELIVERED");
    expect(open.payments.writes().map((write) => write.operation)).toEqual(["deliver-credit-refund"]);
    const statement = open.statement.handle({ method: "GET", path: `/api/v1/charges/students/${STUDENT}/statement`, query: new URLSearchParams() });
    expect(JSON.stringify(statement?.body)).toContain("REFUND");
    expect(code(send(open.payments, "POST", `${BASE}/${APPROVED}/deliver-cash`, undefined, "key-2"))).toBe("credit-refund-already-decided");
  });

  it("delivers a transfer with the bank and the reference, refuses the route that does not match the method, and keeps what was said", () => {
    const { payments } = build();
    send(payments, "POST", `${BASE}/${PENDING}/approve`, undefined, "k-1");

    expect(send(payments, "POST", `${BASE}/${PENDING}/deliver-transfer`, { bankName: "", reference: "abc" }, "k-2")?.status).toBe(400);
    expect(send(payments, "POST", `${BASE}/${PENDING}/deliver-cash`, undefined, "k-3")?.status).toBe(400);
    const response = send(payments, "POST", `${BASE}/${PENDING}/deliver-transfer`, { bankName: " Atlántida ", reference: " TRF-001234 " }, "k-4");

    expect(response?.status).toBe(200);
    const body = response?.body as RefundBody;
    expect(body.status).toBe("DELIVERED");
    expect(body.delivery).toMatchObject({ bankName: "Atlántida", bankReference: "TRF-001234" });
  });
});

describe("the list of refunds in the simulated API", () => {
  it("pages and filters in the server, newest first, and refuses what does not hold", () => {
    const { payments } = build();

    const all = send(payments, "GET", BASE, undefined, null, `studentId=${STUDENT}&page=0&size=1`)?.body as Page<RefundBody>;
    expect(all.total).toBe(2);
    expect(all.items.map((row) => row.id)).toEqual([PENDING]);
    const approved = send(payments, "GET", BASE, undefined, null, `studentId=${STUDENT}&status=APPROVED`)?.body as Page<RefundBody>;
    expect(approved.items.map((row) => row.id)).toEqual([APPROVED]);
    expect(send(payments, "GET", BASE, undefined, null, "status=NOPE")?.status).toBe(400);
    expect(send(payments, "GET", BASE, undefined, null, `studentId=${studentId(2)}`)?.body).toMatchObject({ total: 0 });
  });
});
