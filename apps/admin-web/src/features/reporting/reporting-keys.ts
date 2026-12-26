/**
 * Query keys of the fiscal sequence continuity, general to specific, so a prefix invalidates what it covers: everything the report shows, every list, one
 * list, every detail, one detail (with the page of voided numbers it asked). Nothing writes a literal key inline. The report only reads: it is read again each
 * time it opens, so nothing that issues or voids a document needs to know these keys.
 */
export const continuityKeys = {
  all: ["invoicing", "sequence-continuity"] as const,
  lists: () => [...continuityKeys.all, "list"] as const,
  list: (params: object) => [...continuityKeys.lists(), params] as const,
  details: () => [...continuityKeys.all, "detail"] as const,
  detail: (id: string, params: object) => [...continuityKeys.details(), id, params] as const,
};
