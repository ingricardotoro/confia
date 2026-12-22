import { PAYMENTS_PATH, paymentPath } from "../../shared/navigation/payment-paths.ts";

export { PAYMENTS_PATH, paymentPath };

export const PAYMENTS_PATHS = {
  list: PAYMENTS_PATH,
  register: `${PAYMENTS_PATH}/register`,
  reversals: `${PAYMENTS_PATH}/reversals`,
} as const;

/** The address of one reversal request. The id is encoded, so it can never change the path. */
export const paymentReversalPath = (id: string): string => `${PAYMENTS_PATHS.reversals}/${encodeURIComponent(id)}`;
