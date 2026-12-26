import { z } from "zod";
import { page, pageSize, sortOf } from "../../shared/resource-screen/list-search.ts";

/** The status a range shows, in the order a person reads them. */
export const CONTINUITY_RANGE_STATUSES = ["pending", "active", "exhausted", "expired", "suspended"] as const;

/** The types of document a CAI range numbers. */
export const CONTINUITY_DOCUMENT_TYPES = ["invoice", "credit_note", "debit_note", "receipt"] as const;

/** The sort fields the API accepts for the list. The server's own order, when the address names none, is establishment, emission point, type and first number. */
export const CONTINUITY_SORT_FIELDS = ["establishmentCode", "rangeFrom", "authorizedOn", "issuanceDeadline"] as const;

/**
 * The search parameters of the continuity list: the common ones (`page`, `pageSize`, `sort`) and the two filters the API takes. A parameter that does not hold
 * is dropped, so a bad address never breaks the screen.
 */
export const continuitySearch = z.object({
  page,
  pageSize,
  sort: sortOf(CONTINUITY_SORT_FIELDS),
  documentType: z.enum(CONTINUITY_DOCUMENT_TYPES).optional().catch(undefined),
  status: z.enum(CONTINUITY_RANGE_STATUSES).optional().catch(undefined),
});

export type ContinuitySearch = z.infer<typeof continuitySearch>;

/** The search of the detail of a range: the page of its voided numbers, which the server pages and orders (only by the number). */
export const continuityRangeSearch = z.object({
  page,
  pageSize,
  sort: sortOf(["sequenceNumber"]),
});

export type ContinuityRangeSearch = z.infer<typeof continuityRangeSearch>;
