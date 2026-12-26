import {
  RangeContinuityPageResponse,
  SequenceContinuityDetailResponse,
  type RangeContinuityPageResponseOutput,
  type SequenceContinuityDetailResponseOutput,
} from "@confia/contracts/admin";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The two reads of the fiscal sequence continuity (invoicing-sequence-continuity cut), below `/api/v1/invoicing`. Per CAI range the server counts the documents
 * issued, in force and voided, the voided numbers backed by an approved decision and the numbers with no justification, and shows what an unused range leaves apart.
 * Both are reads that need `reporting:read` and `invoicing:export`: nothing here writes, so nothing sends an `Idempotency-Key`. Every figure is a whole number
 * the server counted (provisional, pending the accountant): paging, order and the two filters are the server's and travel as query parameters, and nothing here,
 * or after it, filters, sorts or derives one.
 */
const BASE = "/api/v1/invoicing";
const { list } = resourceClient(BASE);

export type RangeContinuityPage = RangeContinuityPageResponseOutput;
export type RangeContinuity = RangeContinuityPage["items"][number];
export type SequenceContinuityDetail = SequenceContinuityDetailResponseOutput;
export type ContinuityDocumentType = RangeContinuity["documentType"];
export type ContinuityRangeStatus = RangeContinuity["status"];

export interface SequenceContinuityListParams extends PageParams {
  readonly documentType?: ContinuityDocumentType | undefined;
  /** The status the range shows (an overdue pending or active range shows `expired`). */
  readonly status?: ContinuityRangeStatus | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });

/** One page of ranges with their continuity figures, as the server pages, filters and orders it (establishment, emission point, type and first number when no `sort` is sent). */
export const listSequenceContinuity = (token: string, params: SequenceContinuityListParams): Promise<ApiResult<RangeContinuityPage>> =>
  list("sequence-continuity", RangeContinuityPageResponse, token, params);

/** One range with its unjustified intervals and one server page of its voided numbers (`page`, `size` and `sort` page the voided numbers). */
export const getSequenceContinuity = (token: string, id: string, params: PageParams): Promise<ApiResult<SequenceContinuityDetail>> => {
  const query = new URLSearchParams({ page: String(params.page), size: String(params.size), ...(params.sort === undefined ? {} : { sort: params.sort }) });
  return request({
    method: "GET",
    path: `${BASE}/sequence-continuity/${encodeURIComponent(id)}?${query.toString()}`,
    headers: bearer(token),
    schema: SequenceContinuityDetailResponse,
  });
};
