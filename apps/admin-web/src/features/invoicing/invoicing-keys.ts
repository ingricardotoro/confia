/**
 * Query keys of the CAI ranges, general to specific, so a prefix invalidates what it covers: everything about the ranges,
 * every list, one list, every detail, one detail. Nothing writes a literal key inline.
 */
export const caiRangeKeys = {
  all: ["invoicing", "cai-ranges"] as const,
  lists: () => [...caiRangeKeys.all, "list"] as const,
  list: (params: object) => [...caiRangeKeys.lists(), params] as const,
  details: () => [...caiRangeKeys.all, "detail"] as const,
  detail: (id: string) => [...caiRangeKeys.details(), id] as const,
};
