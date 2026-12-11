import {
  CreditApplication,
  CreditApplicationPage,
  StudentCredit,
  type ApplyCreditRequest,
  type CreditApplicationOutput,
  type CreditApplicationPageOutput,
  type CreditLineOutput,
  type CurrencyCreditOutput,
  type StudentCreditOutput,
} from "@confia/contracts/admin";
import { lenient } from "./charges-operations.ts";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of the credit balance of a student (payments-credit-apply cut), below `/api/v1/payments`. The credit is what the confirmed payments
 * of the student left after their allocations; a person with `payments:create` applies it to the open charges of the same student, oldest payment first.
 * The write moves money (it creates allocations), so it carries the `Idempotency-Key` of the person's intent: the same key and the same body answer the
 * same application, whatever the number of tries. Every amount is a `{ amount, currency }` string the server rounded; nothing here or after it parses,
 * adds or rounds one.
 */
const BASE = "/api/v1/payments";
const { list } = resourceClient(BASE);

export type StudentCreditRecord = StudentCreditOutput;
export type CurrencyCredit = CurrencyCreditOutput;
export type CreditLine = CreditLineOutput;
export type CreditApplicationRecord = CreditApplicationOutput;
export type CreditApplicationPageRecord = CreditApplicationPageOutput;

export interface CreditApplicationListParams extends PageParams {
  readonly studentId: string;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });

/** The credit of a student per currency, with the preview of the charges that would receive it. A picture of one moment: the server computes the plan again when it applies. */
export const getStudentCredit = (token: string, studentId: string): Promise<ApiResult<StudentCreditRecord>> =>
  request({
    method: "GET",
    path: `${BASE}/credit?${new URLSearchParams({ studentId }).toString()}`,
    headers: bearer(token),
    schema: lenient(StudentCredit),
  });

/** One page of the applications of a student, as the server pages and orders it (newest first when no `sort` is sent). */
export const listCreditApplications = (token: string, params: CreditApplicationListParams): Promise<ApiResult<CreditApplicationPageRecord>> =>
  list("credit-applications", lenient(CreditApplicationPage), token, params);

/** Applies the credit of one currency to the open charges of the student: the server answers `201` with the application and its payment-charge pairs. */
export const applyStudentCredit = (token: string, body: ApplyCreditRequest, idempotencyKey: string): Promise<ApiResult<CreditApplicationRecord>> =>
  request({
    method: "POST",
    path: `${BASE}/credit-applications`,
    headers: { ...bearer(token), "Idempotency-Key": idempotencyKey },
    body,
    schema: lenient(CreditApplication),
  });
