/**
 * Query keys of the transfers of credit to a sibling, general to specific. They live below the `payments` prefix, so invalidating that prefix after any
 * payment write also reads them again, and they sit in `shared` because the statement (the charges feature) shows them and a feature never imports
 * another. Nothing writes a literal key inline.
 */
export const creditTransferKeys = {
  all: ["payments", "credit-transfers"] as const,
  siblings: () => [...creditTransferKeys.all, "siblings"] as const,
  siblingList: (studentId: string) => [...creditTransferKeys.siblings(), studentId] as const,
  lists: () => [...creditTransferKeys.all, "list"] as const,
  list: (studentId: string, params: object) => [...creditTransferKeys.lists(), studentId, params] as const,
};
