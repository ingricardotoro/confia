/**
 * Query keys of the credit balance of a student, general to specific. They live below the `payments` prefix, so invalidating that prefix after any
 * payment write also reads the credit again, and they sit in `shared` because the statement (the charges feature) shows them and a feature never
 * imports another. Nothing writes a literal key inline.
 */
export const paymentCreditKeys = {
  all: ["payments", "credit"] as const,
  balances: () => [...paymentCreditKeys.all, "balance"] as const,
  balance: (studentId: string) => [...paymentCreditKeys.balances(), studentId] as const,
  applications: () => [...paymentCreditKeys.all, "applications"] as const,
  applicationList: (studentId: string, params: object) => [...paymentCreditKeys.applications(), studentId, params] as const,
};

/**
 * The prefix of everything the payments read (the lists, the details with their allocations, the reversal requests and the credit). Applying credit creates
 * allocations of existing payments, so a feature other than the payments invalidates it by this prefix, whose literal belongs to the payments feature keys.
 */
export const paymentsReadKeys = { all: ["payments"] as const };
