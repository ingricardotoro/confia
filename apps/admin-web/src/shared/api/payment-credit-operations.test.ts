import { describe, expect, it } from "vitest";
import { creditApplication, creditApplicationPage, creditApplicationRecord, currencyCredit, problem, studentCreditRecord } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { applyStudentCredit, getStudentCredit, listCreditApplications } from "./payment-credit-operations.ts";

// The three operations of the credit of a student over the real transport and the test server: the path, the query, the bearer token, the body and the
// Idempotency-Key of the write, and the schema each answer must meet. The amounts are strings the server rounded.
installMswServer();

const CREDIT = "/api/v1/payments/credit";
const APPLICATIONS = "/api/v1/payments/credit-applications";
const STUDENT = "00000000-0000-4000-8000-000000005001";
const KEY = "5a1f0c1e-4f3e-4d57-9d86-0f6d6d0c1a11";

describe("the credit operations", () => {
  it("reads the credit of a student by the student of the query, with the bearer token, and keeps the amounts as strings", async () => {
    route("get", CREDIT, studentCreditRecord([currencyCredit()], STUDENT));

    const result = await getStudentCredit("tok-1", STUDENT);

    expect(result.kind === "ok" && result.data.credits[0]?.applicable.amount).toBe("300.00");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ studentId: STUDENT });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
  });

  it("lists the applications of the student with page, size and sort as query parameters, and does not send what is absent", async () => {
    route("get", APPLICATIONS, creditApplicationPage([creditApplication()]), creditApplicationPage([]));

    const first = await listCreditApplications("tok", { studentId: STUDENT, page: 1, size: 10, sort: "amount,desc" });
    await listCreditApplications("tok", { studentId: STUDENT, page: 0, size: 10 });

    expect(first.kind).toBe("ok");
    expect(Object.fromEntries(new URLSearchParams(requests()[0]?.search))).toEqual({ studentId: STUDENT, page: "1", size: "10", sort: "amount,desc" });
    expect(Object.fromEntries(new URLSearchParams(requests()[1]?.search))).toEqual({ studentId: STUDENT, page: "0", size: "10" });
  });

  it("applies the credit with the Idempotency-Key and the body as sent, and the same key again after a network failure", async () => {
    route("post", APPLICATIONS, "network-error", creditApplicationRecord(creditApplication()));
    const body = { studentId: STUDENT, currency: "HNL" } as const;

    const first = await applyStudentCredit("tok-2", body, KEY);
    const second = await applyStudentCredit("tok-2", body, KEY);

    expect(first.kind).toBe("network");
    expect(second.kind === "ok" && second.data.amount.amount).toBe("300.00");
    const sent = requests();
    expect(sent.map((one) => one.headers.get("Idempotency-Key"))).toEqual([KEY, KEY]);
    expect(JSON.parse(sent[0]?.body ?? "{}")).toEqual(body);
    expect(sent[0]?.headers.get("Authorization")).toBe("Bearer tok-2");
  });

  it("tells the problem code of a refusal", async () => {
    route("post", APPLICATIONS, problem("nothing-to-apply", 422, { traceId: "01J8Z4K2QF9P0X" }));

    const result = await applyStudentCredit("tok", { studentId: STUDENT, currency: "HNL" }, KEY);

    expect(result.kind === "problem" && result.problem.code).toBe("nothing-to-apply");
    expect(result.kind === "problem" && result.problem.status).toBe(422);
  });
});
