/**
 * Query keys of the payments, general to specific, so a prefix invalidates what it covers: everything the payments show, every list,
 * one list, every detail, one detail. A write that moves money (register, confirm, reject) invalidates the `all` prefix, and with it
 * the statements, the charges of the student and the cashbox, whose keys live in `shared/query-keys`. Nothing writes a literal key inline.
 */
export const paymentKeys = {
  all: ["payments"] as const,
  lists: () => [...paymentKeys.all, "list"] as const,
  list: (params: object) => [...paymentKeys.lists(), params] as const,
  details: () => [...paymentKeys.all, "detail"] as const,
  detail: (id: string) => [...paymentKeys.details(), id] as const,
};

/**
 * Query keys of the reversal requests, general to specific. They live below the payments prefix, so invalidating `paymentKeys.all` after a write also
 * reads again the requests (and the `reversal` that the detail of a payment shows); a request alone can be invalidated by its own prefix.
 */
export const paymentReversalKeys = {
  all: [...paymentKeys.all, "reversal-requests"] as const,
  lists: () => [...paymentReversalKeys.all, "list"] as const,
  list: (params: object) => [...paymentReversalKeys.lists(), params] as const,
  details: () => [...paymentReversalKeys.all, "detail"] as const,
  detail: (id: string) => [...paymentReversalKeys.details(), id] as const,
};
