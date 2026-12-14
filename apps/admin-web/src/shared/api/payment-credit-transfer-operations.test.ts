import { describe, expect, it } from "vitest";
import { creditSiblings, creditTransfer, creditTransferPage, creditTransferRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import {
  approveCreditTransfer,
  listCreditSiblings,
  listCreditTransfers,
  rejectCreditTransfer,
  requestCreditTransfer,
} from "./payment-credit-transfer-operations.ts";

// The five operations of the transfer of credit over the real transport and the test server: the path, the query, the bearer token, the body and the
// Idempotency-Key of each write, and the schema each answer must meet. The amounts are strings the server rounded.
installMswServer();

const BASE = "/api/v1/payments/credit-transfers";
const FROM = "00000000-0000-4000-8000-000000005001";
const TO = "00000000-0000-4000-8000-000000005002";
const ID = "00000000-0000-4000-8000-000000a00001";
const KEY = "5a1f0c1e-4f3e-4d57-9d86-0f6d6d0c1a11";
const REASON = "El hermano tiene una deuda abierta y la familia lo pidió.";

describe("the credit transfer operations", () => {
  it("reads the siblings of a student by the student of the query, with the bearer token, and keeps what they owe as strings", async () => {
    route("get", `${BASE}/siblings`, creditSiblings([{ studentId: TO }], FROM));

    const result = await listCreditSiblings("tok-1", FROM);

    expect(result.kind === "ok" && result.data.siblings[0]?.debts[0]?.owed.amount).toBe("800.00");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ studentId: FROM });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
  });

  it("lists the transfers of the student with page, size and status as query parameters, and does not send what is absent", async () => {
    route("get", BASE, creditTransferPage([creditTransfer()]), creditTransferPage([]));

    const first = await listCreditTransfers("tok", { studentId: FROM, page: 1, size: 10, status: "PENDING" });
    await listCreditTransfers("tok", { studentId: FROM, page: 0, size: 10 });

    expect(first.kind).toBe("ok");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ studentId: FROM, page: "1", size: "10", status: "PENDING" });
    expect(Object.fromEntries(new URLSearchParams(requests()[1]?.search))).toEqual({ studentId: FROM, page: "0", size: "10" });
  });

  it("requests the transfer with the Idempotency-Key and the body as sent, and the same key again after a network failure", async () => {
    route("post", BASE, "network-error", creditTransferRecord(creditTransfer()));
    const body = { fromStudentId: FROM, toStudentId: TO, amount: { amount: "300.00", currency: "HNL" }, reason: REASON };

    const first = await requestCreditTransfer("tok-2", body, KEY);
    const second = await requestCreditTransfer("tok-2", body, KEY);

    expect(first.kind).toBe("network");
    expect(second.kind === "ok" && second.data.status).toBe("PENDING");
    const sent = requests();
    expect(sent.map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
    expect(JSON.parse(sent[0]?.body ?? "{}")).toEqual(body);
    expect(sent[0]?.headers.get("Authorization")).toBe("Bearer tok-2");
  });

  it("approves with the key and no body, and rejects with the key and the reason", async () => {
    route("post", `${BASE}/${ID}/approve`, creditTransferRecord(creditTransfer({ status: "APPROVED" }), 200));
    route("post", `${BASE}/${ID}/reject`, creditTransferRecord(creditTransfer({ status: "REJECTED" }), 200));

    const approved = await approveCreditTransfer("tok", ID, KEY);
    const rejected = await rejectCreditTransfer("tok", ID, { reason: REASON }, KEY);

    expect(approved.kind === "ok" && approved.data.status).toBe("APPROVED");
    expect(rejected.kind === "ok" && rejected.data.status).toBe("REJECTED");
    expect(requests()[0]?.body ?? "").toBe("");
    expect(JSON.parse(requests()[1]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(requests().map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
  });

  it("tells the problem code of a refusal", async () => {
    route("post", BASE, problem("transfer-exceeds-available", 422, { traceId: "01J8Z4K2QF9P0X" }));

    const result = await requestCreditTransfer("tok", { fromStudentId: FROM, toStudentId: TO, amount: { amount: "300.00", currency: "HNL" }, reason: REASON }, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe("transfer-exceeds-available");
    expect(result.kind === "problem" && result.problem.status).toBe(422);
  });
});
