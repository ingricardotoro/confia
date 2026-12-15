import {
  CreditRefund,
  CreditRefundPage,
  type CreditRefundOutput,
  type CreditRefundPageOutput,
  type CreditRefundReasonBody,
  type CreditRefundRequestBody,
  type CreditRefundTransferBody,
} from "@confia/contracts/admin";
import { lenient } from "./charges-operations.ts";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of the refund of the credit of a student to a guardian (payments-credit-refund cut), below `/api/v1/payments/credit-refunds`. A person with
 * `payments:void` asks to give back an amount of the credit of a student to one of their guardians, in cash or by bank transfer; another person with
 * `payments:approve` approves it (the server then reserves the amount, with no entry yet) or rejects it with a reason, and cancels an approved one that was not
 * delivered; when the money really leaves, a cashier (`cashbox:create`, cash) or whoever holds `payments:create` (transfer) marks it delivered and only then the
 * server posts the `REFUND` entry. Every write carries the `Idempotency-Key` of the person's intent: the same key and the same body answer the same result,
 * whatever the number of tries. Every amount is a `{ amount, currency }` string the server rounded; nothing here or after it parses, adds or rounds one.
 */
const PAYMENTS = "/api/v1/payments";
const BASE = `${PAYMENTS}/credit-refunds`;
const { list } = resourceClient(PAYMENTS);

export type CreditRefundRecord = CreditRefundOutput;
export type CreditRefundPageRecord = CreditRefundPageOutput;
export type CreditRefundStatus = CreditRefundOutput["status"];

export interface CreditRefundListParams extends PageParams {
  readonly studentId: string;
  readonly status?: CreditRefundStatus | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });
const keyed = (token: string, idempotencyKey: string): Readonly<Record<string, string>> => ({ ...bearer(token), "Idempotency-Key": idempotencyKey });
const refundPath = (id: string): string => `${BASE}/${encodeURIComponent(id)}`;

/** One page of the refunds of a student, as the server pages, filters and orders it (newest first when no `sort` is sent). */
export const listCreditRefunds = (token: string, params: CreditRefundListParams): Promise<ApiResult<CreditRefundPageRecord>> =>
  list("credit-refunds", lenient(CreditRefundPage), token, params);

/** Asks for the refund: the server answers `201` with the pending request. Nothing moves until another person approves it and the money is delivered. */
export const requestCreditRefund = (token: string, body: CreditRefundRequestBody, idempotencyKey: string): Promise<ApiResult<CreditRefundRecord>> =>
  request({ method: "POST", path: BASE, headers: keyed(token, idempotencyKey), body, schema: lenient(CreditRefund) });

/** Approves a pending request: the server reserves the amount from the payments of the student. It writes no entry and touches no cash. */
export const approveCreditRefund = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<CreditRefundRecord>> =>
  request({ method: "POST", path: `${refundPath(id)}/approve`, headers: keyed(token, idempotencyKey), schema: lenient(CreditRefund) });

/** Rejects a pending request with a reason: nothing is reserved and the credit stays where it was. */
export const rejectCreditRefund = (token: string, id: string, body: CreditRefundReasonBody, idempotencyKey: string): Promise<ApiResult<CreditRefundRecord>> =>
  request({ method: "POST", path: `${refundPath(id)}/reject`, headers: keyed(token, idempotencyKey), body, schema: lenient(CreditRefund) });

/** Cancels an approved refund nobody delivered, with a reason: the reservation is released. */
export const cancelCreditRefund = (token: string, id: string, body: CreditRefundReasonBody, idempotencyKey: string): Promise<ApiResult<CreditRefundRecord>> =>
  request({ method: "POST", path: `${refundPath(id)}/cancel`, headers: keyed(token, idempotencyKey), body, schema: lenient(CreditRefund) });

/** Marks an approved cash refund delivered by the cashier of their own open session: the server writes the `refund_out` movement and the `REFUND` entry. */
export const deliverCreditRefundInCash = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<CreditRefundRecord>> =>
  request({ method: "POST", path: `${refundPath(id)}/deliver-cash`, headers: keyed(token, idempotencyKey), schema: lenient(CreditRefund) });

/** Marks an approved transfer refund delivered with the bank and the reference of the transfer: the server writes the `REFUND` entry. */
export const deliverCreditRefundByTransfer = (token: string, id: string, body: CreditRefundTransferBody, idempotencyKey: string): Promise<ApiResult<CreditRefundRecord>> =>
  request({ method: "POST", path: `${refundPath(id)}/deliver-transfer`, headers: keyed(token, idempotencyKey), body, schema: lenient(CreditRefund) });
