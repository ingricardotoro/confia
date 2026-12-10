import {
  PaymentReversalPageResponse,
  PaymentReversalResponse,
  type PaymentReversalPageResponseOutput,
  type PaymentReversalResponseOutput,
  type ReversalReasonBody,
} from "@confia/contracts/admin";
import { lenient } from "./charges-operations.ts";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of the reversal of a payment (payments-reversal cut), below `/api/v1/payments`. A request to reverse a confirmed payment is born
 * pending; another person with `payments:approve` approves it (the server then posts the `REVERSAL` in the ledger, takes the cash out of its open
 * session when it was cash, and the payment becomes reversed) or rejects it with a reason. The three writes move or may move money, so each carries the
 * `Idempotency-Key` of the person's intent: the same key and the same body answer the same result, whatever the number of tries. Every amount is a
 * `{ amount, currency }` string the server rounded; nothing here or after it parses, adds or rounds one.
 */
const { list } = resourceClient("/api/v1/payments");

export type PaymentReversal = PaymentReversalResponseOutput;
export type PaymentReversalPage = PaymentReversalPageResponseOutput;
export type PaymentReversalStatus = PaymentReversalResponseOutput["status"];

export interface PaymentReversalListParams extends PageParams {
  readonly status?: PaymentReversalStatus | undefined;
  readonly studentId?: string | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });
const keyed = (token: string, idempotencyKey: string): Readonly<Record<string, string>> => ({ ...bearer(token), "Idempotency-Key": idempotencyKey });
const requestPath = (id: string): string => `/api/v1/payments/reversal-requests/${encodeURIComponent(id)}`;

/** One page of requests, as the server pages, filters and orders it (newest first when no `sort` is sent). */
export const listPaymentReversals = (token: string, params: PaymentReversalListParams): Promise<ApiResult<PaymentReversalPage>> =>
  list("reversal-requests", lenient(PaymentReversalPageResponse), token, params);

/** One request with its decision, when it has one. */
export const getPaymentReversal = (token: string, id: string): Promise<ApiResult<PaymentReversal>> =>
  request({ method: "GET", path: requestPath(id), headers: bearer(token), schema: lenient(PaymentReversalResponse) });

/** Asks for the reversal of a confirmed payment: the server answers `201` with the pending request. Nothing moves until another person approves it. */
export const requestPaymentReversal = (token: string, paymentId: string, body: ReversalReasonBody, idempotencyKey: string): Promise<ApiResult<PaymentReversal>> =>
  request({
    method: "POST",
    path: `/api/v1/payments/${encodeURIComponent(paymentId)}/reversal-requests`,
    headers: keyed(token, idempotencyKey),
    body,
    schema: lenient(PaymentReversalResponse),
  });

/** Approves a pending request, which posts the reversal in the ledger and, for cash, the outgoing movement of its open session. */
export const approvePaymentReversal = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<PaymentReversal>> =>
  request({ method: "POST", path: `${requestPath(id)}/approve`, headers: keyed(token, idempotencyKey), schema: lenient(PaymentReversalResponse) });

/** Rejects a pending request with a reason: nothing is posted and the payment stays confirmed. */
export const rejectPaymentReversal = (token: string, id: string, body: ReversalReasonBody, idempotencyKey: string): Promise<ApiResult<PaymentReversal>> =>
  request({ method: "POST", path: `${requestPath(id)}/reject`, headers: keyed(token, idempotencyKey), body, schema: lenient(PaymentReversalResponse) });
