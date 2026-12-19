import {
  CaiRangePageResponse,
  CaiRangeResponse,
  type CaiRangePageResponseOutput,
  type CaiRangeResponseOutput,
  type RegisterCaiRangeRequest,
  type SuspendCaiRangeRequest,
} from "@confia/contracts/admin";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of `/api/v1/invoicing/cai-ranges` (invoicing-cai-ranges cut). Each takes the access token as a parameter: this
 * module knows no session. A CAI range is fiscal configuration and books nothing in the ledger, so none sends an
 * `Idempotency-Key`: repeating a registration, an activation or a suspension is refused by the overlap or by the state of the
 * range. The consumption, the days remaining and the alert level are the server's: nothing here computes them. Paging, order and
 * the status filter are the server's too, and travel as query parameters.
 */
const BASE = "/api/v1/invoicing";
const { list } = resourceClient(BASE);

export type { PageParams };

export type CaiRange = CaiRangeResponseOutput;
export type CaiRangePage = CaiRangePageResponseOutput;
export type CaiRangeStatus = CaiRange["status"];
export type CaiDocumentType = CaiRange["documentType"];
export type CaiAlertLevel = CaiRange["consumption"]["alertLevel"];

export interface CaiRangeListParams extends PageParams {
  /** The status the range shows (an overdue pending or active range shows `expired`). */
  readonly status?: CaiRangeStatus | undefined;
}

const rangePath = (id: string): string => `${BASE}/cai-ranges/${encodeURIComponent(id)}`;
const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });

export const listCaiRanges = (token: string, params: CaiRangeListParams): Promise<ApiResult<CaiRangePage>> =>
  list("cai-ranges", CaiRangePageResponse, token, params);

export const getCaiRange = (token: string, id: string): Promise<ApiResult<CaiRange>> =>
  request({ method: "GET", path: rangePath(id), headers: bearer(token), schema: CaiRangeResponse });

/** Registers what the SAR authorized. The range is born pending: another person activates it. */
export const registerCaiRange = (token: string, body: RegisterCaiRangeRequest): Promise<ApiResult<CaiRange>> =>
  request({ method: "POST", path: `${BASE}/cai-ranges`, headers: bearer(token), body, schema: CaiRangeResponse });

/** Activates a pending range. It takes no body, and the server refuses the person who registered it. */
export const activateCaiRange = (token: string, id: string): Promise<ApiResult<CaiRange>> =>
  request({ method: "POST", path: `${rangePath(id)}/activation`, headers: bearer(token), schema: CaiRangeResponse });

/** Suspends a pending or an active range, with the reason. There is no reactivation. */
export const suspendCaiRange = (token: string, id: string, body: SuspendCaiRangeRequest): Promise<ApiResult<CaiRange>> =>
  request({ method: "POST", path: `${rangePath(id)}/suspension`, headers: bearer(token), body, schema: CaiRangeResponse });
