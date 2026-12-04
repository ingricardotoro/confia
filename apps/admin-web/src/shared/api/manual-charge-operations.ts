import {
  ManualChargePageResponse,
  ManualChargeRequestResponse,
  type ManualChargePageResponseOutput,
  type ManualChargeRejectBody,
  type ManualChargeRequestBody,
  type ManualChargeRequestResponseOutput,
} from "@confia/contracts/admin";
import { lenient } from "./charges-operations.ts";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of `/api/v1/charges/manual-charge-requests` (charges-manual-charges cut). A request for a charge outside the plan is born pending;
 * another person approves it (the server then creates the `MANUAL` charge and books it) or rejects it with a reason. The three writes move or may
 * move money, so each carries the `Idempotency-Key` of the person's intent: the same key and the same body answer the same result, whatever the
 * number of tries. Every amount is a `{ amount, currency }` string the server computed and rounded; nothing here or after it parses, adds or rounds one.
 */
const { list } = resourceClient("/api/v1/charges");

export type ManualCharge = ManualChargeRequestResponseOutput;
export type ManualChargePage = ManualChargePageResponseOutput;
export type ManualChargeStatus = ManualChargeRequestResponseOutput["status"];

export interface ManualChargeListParams extends PageParams {
  readonly status?: ManualChargeStatus | undefined;
  readonly studentId?: string | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });
const keyed = (token: string, idempotencyKey: string): Readonly<Record<string, string>> => ({ ...bearer(token), "Idempotency-Key": idempotencyKey });
const pathOf = (id: string): string => `/api/v1/charges/manual-charge-requests/${encodeURIComponent(id)}`;

/** One page of requests, as the server pages, filters and orders it (newest first when no `sort` is sent). */
export const listManualCharges = (token: string, params: ManualChargeListParams): Promise<ApiResult<ManualChargePage>> =>
  list("manual-charge-requests", lenient(ManualChargePageResponse), token, params);

/** One request with its decision, when it has one. */
export const getManualCharge = (token: string, id: string): Promise<ApiResult<ManualCharge>> =>
  request({ method: "GET", path: pathOf(id), headers: bearer(token), schema: lenient(ManualChargeRequestResponse) });

/** Asks for a manual charge: the server answers `201` with the pending request and the tax and total it computed. */
export const requestManualCharge = (token: string, body: ManualChargeRequestBody, idempotencyKey: string): Promise<ApiResult<ManualCharge>> =>
  request({
    method: "POST",
    path: "/api/v1/charges/manual-charge-requests",
    headers: keyed(token, idempotencyKey),
    body,
    schema: lenient(ManualChargeRequestResponse),
  });

/** Approves a pending request, which creates the charge. */
export const approveManualCharge = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<ManualCharge>> =>
  request({ method: "POST", path: `${pathOf(id)}/approve`, headers: keyed(token, idempotencyKey), schema: lenient(ManualChargeRequestResponse) });

/** Rejects a pending request with a reason. */
export const rejectManualCharge = (token: string, id: string, body: ManualChargeRejectBody, idempotencyKey: string): Promise<ApiResult<ManualCharge>> =>
  request({ method: "POST", path: `${pathOf(id)}/reject`, headers: keyed(token, idempotencyKey), body, schema: lenient(ManualChargeRequestResponse) });
