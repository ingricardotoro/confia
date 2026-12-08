import {
  AdjustmentPageResponse,
  AdjustmentRequestResponse,
  type AdjustmentPageResponseOutput,
  type AdjustmentRejectBody,
  type AdjustmentRequestBody,
  type AdjustmentRequestResponseOutput,
} from "@confia/contracts/admin";
import { lenient } from "./charges-operations.ts";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of `/api/v1/charges/adjustment-requests` (charges-adjustments cut). A request to take an amount off what is owed on one charge is born
 * pending; another person approves it (the server then posts an `ADJUSTMENT` entry in the ledger) or rejects it with a reason. The three writes move or
 * may move money, so each carries the `Idempotency-Key` of the person's intent: the same key and the same body answer the same result, whatever the
 * number of tries. Every amount is a `{ amount, currency }` string the server computed and rounded; nothing here or after it parses, adds or rounds one.
 */
const { list } = resourceClient("/api/v1/charges");

export type Adjustment = AdjustmentRequestResponseOutput;
export type AdjustmentPage = AdjustmentPageResponseOutput;
export type AdjustmentStatus = AdjustmentRequestResponseOutput["status"];

export interface AdjustmentListParams extends PageParams {
  readonly status?: AdjustmentStatus | undefined;
  readonly studentId?: string | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });
const keyed = (token: string, idempotencyKey: string): Readonly<Record<string, string>> => ({ ...bearer(token), "Idempotency-Key": idempotencyKey });
const pathOf = (id: string): string => `/api/v1/charges/adjustment-requests/${encodeURIComponent(id)}`;

/** One page of requests, as the server pages, filters and orders it (newest first when no `sort` is sent). */
export const listAdjustments = (token: string, params: AdjustmentListParams): Promise<ApiResult<AdjustmentPage>> =>
  list("adjustment-requests", lenient(AdjustmentPageResponse), token, params);

/** One request with its decision, when it has one. */
export const getAdjustment = (token: string, id: string): Promise<ApiResult<Adjustment>> =>
  request({ method: "GET", path: pathOf(id), headers: bearer(token), schema: lenient(AdjustmentRequestResponse) });

/** Asks for an adjustment: the server answers `201` with the pending request. The ledger does not change until another person approves it. */
export const requestAdjustment = (token: string, body: AdjustmentRequestBody, idempotencyKey: string): Promise<ApiResult<Adjustment>> =>
  request({ method: "POST", path: "/api/v1/charges/adjustment-requests", headers: keyed(token, idempotencyKey), body, schema: lenient(AdjustmentRequestResponse) });

/** Approves a pending request, which posts the adjustment in the ledger. */
export const approveAdjustment = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<Adjustment>> =>
  request({ method: "POST", path: `${pathOf(id)}/approve`, headers: keyed(token, idempotencyKey), schema: lenient(AdjustmentRequestResponse) });

/** Rejects a pending request with a reason. */
export const rejectAdjustment = (token: string, id: string, body: AdjustmentRejectBody, idempotencyKey: string): Promise<ApiResult<Adjustment>> =>
  request({ method: "POST", path: `${pathOf(id)}/reject`, headers: keyed(token, idempotencyKey), body, schema: lenient(AdjustmentRequestResponse) });
