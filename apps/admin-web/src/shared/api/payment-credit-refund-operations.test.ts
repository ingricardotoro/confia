import { describe, expect, it } from "vitest";
import { creditRefund, creditRefundPage, creditRefundRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import {
  approveCreditRefund,
  cancelCreditRefund,
  deliverCreditRefundByTransfer,
  deliverCreditRefundInCash,
  listCreditRefunds,
  rejectCreditRefund,
  requestCreditRefund,
} from "./payment-credit-refund-operations.ts";

// The seven operations of the refund of credit over the real transport and the test server: the path, the query, the bearer token, the body and the
// Idempotency-Key of each write, and the schema each answer must meet. The amounts are strings the server rounded.
installMswServer();

const BASE = "/api/v1/payments/credit-refunds";
const STUDENT = "00000000-0000-4000-8000-000000005001";
const GUARDIAN = "00000000-0000-4000-8000-000000006001";
const ID = "00000000-0000-4000-8000-000000b00001";
const KEY = "5a1f0c1e-4f3e-4d57-9d86-0f6d6d0c1a11";
const REASON = "La familia pidió que se devuelva el saldo a favor.";

describe("the credit refund operations", () => {
  it("lists the refunds of the student with page, size and status as query parameters, and does not send what is absent", async () => {
    route("get", BASE, creditRefundPage([creditRefund()]), creditRefundPage([]));

    const first = await listCreditRefunds("tok-1", { studentId: STUDENT, page: 1, size: 10, status: "APPROVED" });
    await listCreditRefunds("tok-1", { studentId: STUDENT, page: 0, size: 10 });

    expect(first.kind === "ok" && first.data.items[0]?.amount.amount).toBe("300.00");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ studentId: STUDENT, page: "1", size: "10", status: "APPROVED" });
    expect(Object.fromEntries(new URLSearchParams(requests()[1]?.search))).toEqual({ studentId: STUDENT, page: "0", size: "10" });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
  });

  it("requests the refund with the Idempotency-Key and the body as sent, and the same key again after a network failure", async () => {
    route("post", BASE, "network-error", creditRefundRecord(creditRefund()));
    const body = { studentId: STUDENT, guardianId: GUARDIAN, method: "CASH" as const, amount: { amount: "300.00", currency: "HNL" }, reason: REASON };

    const first = await requestCreditRefund("tok-2", body, KEY);
    const second = await requestCreditRefund("tok-2", body, KEY);

    expect(first.kind).toBe("network");
    expect(second.kind === "ok" && second.data.status).toBe("PENDING");
    expect(requests().map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
    expect(JSON.parse(requests()[0]?.body ?? "{}")).toEqual(body);
  });

  it("approves and delivers in cash with the key and no body", async () => {
    route("post", `${BASE}/${ID}/approve`, creditRefundRecord(creditRefund({ status: "APPROVED" }), 200));
    route("post", `${BASE}/${ID}/deliver-cash`, creditRefundRecord(creditRefund({ status: "DELIVERED" }), 200));

    const approved = await approveCreditRefund("tok", ID, KEY);
    const delivered = await deliverCreditRefundInCash("tok", ID, KEY);

    expect(approved.kind === "ok" && approved.data.status).toBe("APPROVED");
    expect(delivered.kind === "ok" && delivered.data.status).toBe("DELIVERED");
    expect(requests().map((one) => one.body)).toEqual(["", ""]);
    expect(requests().map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
  });

  it("rejects and cancels with the key and the reason, and delivers by transfer with the bank and the reference", async () => {
    route("post", `${BASE}/${ID}/reject`, creditRefundRecord(creditRefund({ status: "REJECTED" }), 200));
    route("post", `${BASE}/${ID}/cancel`, creditRefundRecord(creditRefund({ status: "CANCELLED" }), 200));
    route("post", `${BASE}/${ID}/deliver-transfer`, creditRefundRecord(creditRefund({ status: "DELIVERED", method: "BANK_TRANSFER" }), 200));

    const rejected = await rejectCreditRefund("tok", ID, { reason: REASON }, KEY);
    const cancelled = await cancelCreditRefund("tok", ID, { reason: REASON }, KEY);
    const delivered = await deliverCreditRefundByTransfer("tok", ID, { bankName: "Banco Atlántida", reference: "TRF-001234" }, KEY);

    expect(rejected.kind === "ok" && rejected.data.status).toBe("REJECTED");
    expect(cancelled.kind === "ok" && cancelled.data.status).toBe("CANCELLED");
    expect(delivered.kind === "ok" && delivered.data.status).toBe("DELIVERED");
    expect(JSON.parse(requests()[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(JSON.parse(requests()[1]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(JSON.parse(requests()[2]?.body ?? "{}")).toEqual({ bankName: "Banco Atlántida", reference: "TRF-001234" });
    expect(requests().map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY, KEY]);
  });

  it("tells the problem code of a refusal", async () => {
    route("post", BASE, problem("refund-exceeds-available", 422, { traceId: "01J8Z4K2QF9P0X" }));

    const result = await requestCreditRefund("tok", { studentId: STUDENT, guardianId: GUARDIAN, method: "CASH", amount: { amount: "300.00", currency: "HNL" }, reason: REASON }, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe("refund-exceeds-available");
    expect(result.kind === "problem" && result.problem.status).toBe(422);
  });
});
