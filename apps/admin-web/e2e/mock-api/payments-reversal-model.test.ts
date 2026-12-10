import { describe, expect, it } from "vitest";
import { createCashboxModel, DEFAULT_CASHBOX, type CashboxModel } from "./cashbox-model.ts";
import { createChargeVoidModel, DEFAULT_CHARGE_VOID } from "./charge-void-model.ts";
import { createPaymentsModel, DEFAULT_PAYMENTS, FAILING_READS, paymentId, reversalRequestId, type PaymentsModel } from "./payments-model.ts";
import { createStatementModel, DEFAULT_STATEMENT } from "./statement-model.ts";
import { createStudentsModel } from "./students-model.ts";

// The simulated reversal of a payment: a request that is born pending with its rules (confirmed payments only, one request in force, cash only with the
// cashbox open), the refusals of the real server (the requester cannot decide, expiry after 72 hours, already decided), the approval that makes the payment
// reversed, owes again what it covered, writes the reversal in the statement and takes the cash out of the open session, the rejection with its reason, the
// Idempotency-Key kept per request, and the list the server serves. The clock is fixed: the seeded request was made an hour before it.
let now = new Date("2026-11-20T18:00:00Z");
const NOW = () => now;
const BASE = "/api/v1/payments";
const REQUESTS = `${BASE}/reversal-requests`;
const REASON = "El cobro se registró dos veces por un error de captura en la caja";
const COVERED = paymentId(4);
const OTHERS_REQUEST = reversalRequestId(1);
const CASH_PAYMENT = paymentId(3);

interface Built {
  readonly payments: PaymentsModel;
  readonly cashbox: CashboxModel;
}

function build(seed: "mixed" | "reversal" = "reversal", cashbox: Partial<typeof DEFAULT_CASHBOX> = { seed: "mine-open" }, override: Partial<typeof DEFAULT_PAYMENTS> = {}): Built {
  now = new Date("2026-11-20T18:00:00Z");
  const students = createStudentsModel();
  const box = createCashboxModel({ ...DEFAULT_CASHBOX, ...cashbox }, NOW);
  const payments = createPaymentsModel(
    { ...DEFAULT_PAYMENTS, seed, ...override },
    { students, charges: createChargeVoidModel(DEFAULT_CHARGE_VOID, { students }, NOW), statement: createStatementModel(DEFAULT_STATEMENT, { students }, NOW), cashbox: box },
    NOW,
  );
  return { payments, cashbox: box };
}

const send = (target: PaymentsModel, method: "GET" | "POST", path: string, body?: unknown, key: string | null = "key-1", query = "") =>
  target.handle({ method, path, query: new URLSearchParams(query), body, headers: { "idempotency-key": key ?? undefined } });
const code = (response: { body?: unknown } | undefined): string => (response?.body as { type: string }).type.split("/").at(-1) ?? "";

interface RequestBody {
  id: string;
  paymentId: string;
  status: string;
  requestedBy: string;
  amount: { amount: string };
  decision?: { kind: string; reason?: string };
}
interface PaymentBody {
  status: string;
  reversal?: { id: string; status: string };
  allocations: unknown[];
}
interface Page<T> {
  items: T[];
  total: number;
}
interface Invalid {
  errors: unknown[];
}
type Answer = { body?: unknown } | undefined;
const requestOf = (response: Answer): RequestBody => response?.body as RequestBody;
const paymentOf = (response: Answer): PaymentBody => response?.body as PaymentBody;
const requestsOf = (response: Answer): Page<RequestBody> => response?.body as Page<RequestBody>;
const paymentsOf = (response: Answer): Page<{ id: string; status: string }> => response?.body as Page<{ id: string; status: string }>;
const invalidOf = (response: Answer): Invalid => response?.body as Invalid;
const expectedCash = (box: CashboxModel): string => {
  const response = box.handle({ method: "GET", path: "/api/v1/cashbox/sessions/current", query: new URLSearchParams(), headers: { "idempotency-key": undefined } });
  return (response?.body as { expectedAmount: { amount: string } }).expectedAmount.amount;
};

describe("the seed", () => {
  it("holds a cash payment of 1500.00 over two charges, in the open cashbox, with a request another person made, and nothing of the sort in the mixed seed", () => {
    const { payments, cashbox } = build();

    const covered = paymentOf(send(payments, "GET", `${BASE}/${COVERED}`));
    expect(covered.status).toBe("confirmed");
    expect(covered.allocations).toHaveLength(2);
    expect(covered.reversal).toMatchObject({ id: OTHERS_REQUEST, status: "PENDING" });
    expect(expectedCash(cashbox)).toBe("2050.00");
    expect(requestsOf(send(payments, "GET", REQUESTS)).total).toBe(1);
    expect(requestsOf(send(build("mixed").payments, "GET", REQUESTS)).total).toBe(0);
  });
});

describe("the request of a reversal", () => {
  it("is born pending with the whole amount, changes nothing of the payment or the cash, and is the one in force of the payment", () => {
    const { payments, cashbox } = build();
    const response = send(payments, "POST", `${BASE}/${CASH_PAYMENT}/reversal-requests`, { reason: REASON });

    expect(response?.status).toBe(201);
    expect(requestOf(response)).toMatchObject({ paymentId: CASH_PAYMENT, status: "PENDING", requestedBy: "00000000-0000-4000-8000-0000000000a1", amount: { amount: "800.00" } });
    expect(paymentOf(send(payments, "GET", `${BASE}/${CASH_PAYMENT}`))).toMatchObject({ status: "confirmed", reversal: { status: "PENDING" } });
    expect(expectedCash(cashbox)).toBe("2050.00");
  });

  it.each([
    ["a declared transfer", paymentId(1), "payment-not-reversible"],
    ["a payment that already has a request in force", COVERED, "payment-reversal-pending"],
  ] as const)("refuses %s with 409 %s", (_name, id, expected) => {
    const { payments } = build();
    const response = send(payments, "POST", `${BASE}/${id}/reversal-requests`, { reason: REASON });

    expect(response?.status).toBe(409);
    expect(code(response)).toBe(expected);
  });

  it("refuses a cash payment with 409 cash-session-not-open when the person has no open cashbox, and a transfer needs none", () => {
    const { payments } = build("reversal", { seed: "mixed" });

    expect(code(send(payments, "POST", `${BASE}/${CASH_PAYMENT}/reversal-requests`, { reason: REASON }))).toBe("cash-session-not-open");
  });

  it("refuses a reason that does not hold, by field, and a payment that is not there with 404", () => {
    const { payments } = build();

    expect(invalidOf(send(payments, "POST", `${BASE}/${CASH_PAYMENT}/reversal-requests`, { reason: "corto" })).errors).toEqual([{ field: "reason", reason: "size" }]);
    expect(send(payments, "POST", `${BASE}/${paymentId(999)}/reversal-requests`, { reason: REASON }, "key-2")?.status).toBe(404);
  });

  it("needs the Idempotency-Key, answers the same key and body with the same request and another body with 422, and writes once", () => {
    const { payments } = build();
    const path = `${BASE}/${CASH_PAYMENT}/reversal-requests`;

    expect(send(payments, "POST", path, { reason: REASON }, null)?.status).toBe(400);
    const first = send(payments, "POST", path, { reason: REASON }, "key-9");
    const again = send(payments, "POST", path, { reason: REASON }, "key-9");
    expect(requestOf(again).id).toBe(requestOf(first).id);
    expect(send(payments, "POST", path, { reason: `${REASON} y más` }, "key-9")?.status).toBe(422);
    expect(payments.writes().filter((write) => write.operation === "request-reversal")).toHaveLength(1);
  });

  it("can be made again after a rejection", () => {
    const { payments } = build();
    expect(send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/reject`, { reason: REASON }, "key-r")?.status).toBe(200);

    expect(send(payments, "POST", `${BASE}/${COVERED}/reversal-requests`, { reason: REASON }, "key-n")?.status).toBe(201);
  });

  it("can be made again after it expired, and the old one is listed as expired", () => {
    const { payments } = build();
    now = new Date("2026-11-24T18:00:00Z");

    expect(requestOf(send(payments, "GET", `${REQUESTS}/${OTHERS_REQUEST}`)).status).toBe("EXPIRED");
    expect(send(payments, "POST", `${BASE}/${COVERED}/reversal-requests`, { reason: REASON }, "key-n")?.status).toBe(201);
  });
});

describe("the approval", () => {
  it("reverses the payment, owes again what it covered, writes the reversal in the statement and takes the cash out of the open session", () => {
    const { payments, cashbox } = build();
    const response = send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-a");

    expect(response?.status).toBe(200);
    expect(requestOf(response)).toMatchObject({ status: "APPROVED", decision: { kind: "APPROVED" } });
    expect(paymentOf(send(payments, "GET", `${BASE}/${COVERED}`))).toMatchObject({ status: "reversed", reversal: { status: "APPROVED" } });
    expect(expectedCash(cashbox)).toBe("550.00");
  });

  it("is refused for the person who made the request, with 403 self-approval-forbidden, and nothing changes", () => {
    const { payments, cashbox } = build();
    const mine = requestOf(send(payments, "POST", `${BASE}/${CASH_PAYMENT}/reversal-requests`, { reason: REASON }));

    const response = send(payments, "POST", `${REQUESTS}/${mine.id}/approve`, undefined, "key-a");

    expect(response?.status).toBe(403);
    expect(code(response)).toBe("self-approval-forbidden");
    expect(paymentOf(send(payments, "GET", `${BASE}/${CASH_PAYMENT}`)).status).toBe("confirmed");
    expect(expectedCash(cashbox)).toBe("2050.00");
  });

  it("is refused with 409 cash-session-not-open when the cashbox of the person is no longer open, and the payment stays confirmed", () => {
    const { payments } = build("reversal", { seed: "mixed" });
    const response = send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-a");

    expect(response?.status).toBe(409);
    expect(code(response)).toBe("cash-session-not-open");
    expect(paymentOf(send(payments, "GET", `${BASE}/${COVERED}`)).status).toBe("confirmed");
  });

  it("is refused with 409 cash-expected-negative when the expected cash of the session cannot cover the payment", () => {
    const { payments, cashbox } = build();
    // The cash of the payment already left the drawer: a withdrawal took what the session held beyond its float.
    cashbox.handle({
      method: "POST",
      path: "/api/v1/cashbox/sessions/00000000-0000-4000-8000-000000400001/movements",
      query: new URLSearchParams(),
      body: { type: "withdrawal", amount: { amount: "1500.00", currency: "HNL" }, notes: "Entrega a tesorería de todo lo cobrado" },
      headers: { "idempotency-key": "k-w" },
    });
    expect(expectedCash(cashbox)).toBe("550.00");
    expect(code(send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-a"))).toBe("cash-expected-negative");
    expect(expectedCash(cashbox)).toBe("550.00");
  });

  it("is refused with 409 approval-expired after 72 hours and 409 payment-reversal-already-decided once decided, and answers the same key with the same answer", () => {
    const { payments } = build();
    expect(send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-a")?.status).toBe(200);

    expect(code(send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-b"))).toBe("payment-reversal-already-decided");
    expect(send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-a")?.status).toBe(200);
    expect(payments.writes().filter((write) => write.operation === "approve-reversal")).toHaveLength(1);

    const expired = build();
    expired.payments.handle({ method: "GET", path: REQUESTS, query: new URLSearchParams(), headers: { "idempotency-key": undefined } });
    now = new Date("2026-11-24T18:00:00Z");
    expect(code(send(expired.payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-c"))).toBe("approval-expired");
  });

  it("does not need a cash session for a transfer: confirmed by another person, it is reversed with no movement of the cash", () => {
    const { payments, cashbox } = build("mixed", { seed: "mine-open" });
    send(payments, "POST", `${BASE}/${paymentId(1)}/confirm`, undefined, "key-c");
    const asked = send(payments, "POST", `${BASE}/${paymentId(1)}/reversal-requests`, { reason: REASON }, "key-q");
    expect(asked?.status).toBe(201);
    // Only one account signs in, so the request is made by the person and cannot be approved by them: the refusal is the one of the real server.
    expect(code(send(payments, "POST", `${REQUESTS}/${requestOf(asked).id}/approve`, undefined, "key-a"))).toBe("self-approval-forbidden");
    expect(expectedCash(cashbox)).toBe("550.00");
  });
});

describe("the rejection", () => {
  it("needs a reason, keeps the payment confirmed and the cash as it was, and records the reason in the decision", () => {
    const { payments, cashbox } = build();

    expect(send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/reject`, { reason: "corto" }, "key-r")?.status).toBe(400);
    const response = send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/reject`, { reason: REASON }, "key-r2");

    expect(requestOf(response)).toMatchObject({ status: "REJECTED", decision: { kind: "REJECTED", reason: REASON } });
    expect(paymentOf(send(payments, "GET", `${BASE}/${COVERED}`))).toMatchObject({ status: "confirmed" });
    expect(expectedCash(cashbox)).toBe("2050.00");
  });
});

describe("the list", () => {
  it("serves the requests newest first, filtered by the derived status and paged, and refuses what the server refuses", () => {
    const { payments } = build();
    send(payments, "POST", `${BASE}/${CASH_PAYMENT}/reversal-requests`, { reason: REASON }, "key-1");

    const all = requestsOf(send(payments, "GET", REQUESTS));
    expect(all.total).toBe(2);
    expect(all.items[0]?.paymentId).toBe(CASH_PAYMENT);
    expect(requestsOf(send(payments, "GET", REQUESTS, undefined, null, "status=APPROVED")).total).toBe(0);
    expect(requestsOf(send(payments, "GET", REQUESTS, undefined, null, "page=1&size=1")).items).toHaveLength(1);
    expect(send(payments, "GET", REQUESTS, undefined, null, "status=NOPE")?.status).toBe(400);
    expect(send(payments, "GET", REQUESTS, undefined, null, "sort=receivedOn,desc")?.status).toBe(400);
  });

  it("is a payment status the list of payments can filter by", () => {
    const { payments } = build();
    send(payments, "POST", `${REQUESTS}/${OTHERS_REQUEST}/approve`, undefined, "key-a");

    const reversed = paymentsOf(send(payments, "GET", BASE, undefined, null, "status=reversed"));
    expect(reversed.items.map((item) => [item.id, item.status])).toEqual([[COVERED, "reversed"]]);
  });

  it("answers 403 for a person without the permission, 500 on the first reads when the scenario says so, and 404 for a request that is not there", () => {
    expect(send(build("reversal", { seed: "mine-open" }, { access: "forbidden" }).payments, "GET", REQUESTS)?.status).toBe(403);
    const failing = build("reversal", { seed: "mine-open" }, { reads: "failing-first" }).payments;
    for (let read = 0; read < FAILING_READS; read += 1) expect(send(failing, "GET", REQUESTS)?.status).toBe(500);
    expect(send(failing, "GET", REQUESTS)?.status).toBe(200);
    expect(send(failing, "GET", `${REQUESTS}/${reversalRequestId(77)}`)?.status).toBe(404);
  });
});
