/**
 * Query keys of the refunds of credit to a guardian, general to specific. They live below the `payments` prefix, so invalidating that prefix after any
 * payment write also reads them again, and they sit in `shared` because the statement (the charges feature) shows them and a feature never imports another.
 * The guardians a refund can go to are read from the guardians of the student and kept apart from the refunds, so a write of a refund does not read them
 * again. Nothing writes a literal key inline.
 */
export const creditRefundKeys = {
  all: ["payments", "credit-refunds"] as const,
  lists: () => [...creditRefundKeys.all, "list"] as const,
  list: (studentId: string, params: object) => [...creditRefundKeys.lists(), studentId, params] as const,
  guardians: () => [...creditRefundKeys.all, "guardians"] as const,
  guardianList: (studentId: string) => [...creditRefundKeys.guardians(), studentId] as const,
};
