import { z } from "zod";
import { page, pageSize, sortOf } from "../../shared/resource-screen/list-search.ts";

/** The statuses a range shows, in the order a person reads them. An overdue pending or active range shows `expired`. */
export const CAI_RANGE_STATUSES = ["pending", "active", "exhausted", "expired", "suspended"] as const;

/** The sort fields the API accepts. The server's own order, when the address names none, is the nearest deadline first. */
export const CAI_RANGE_SORT_FIELDS = ["issuanceDeadline", "authorizedOn", "createdAt"] as const;

/**
 * The search parameters of the CAI ranges list: the common ones (`page`, `pageSize`, `sort`) and the one filter the API takes,
 * `status`. A parameter that does not hold is dropped, so a bad URL never breaks the screen.
 */
export const caiRangesSearch = z.object({
  page,
  pageSize,
  sort: sortOf(CAI_RANGE_SORT_FIELDS),
  status: z.enum(CAI_RANGE_STATUSES).optional().catch(undefined),
});

export type CaiRangesSearch = z.infer<typeof caiRangesSearch>;
