/** The path of the payments area. It has the list of payments at its own address and the register of a payment and the detail of one below it. */
export const PAYMENTS_PATH = "/payments";

/** The address of one payment. The id is encoded, so it can never change the path. It is in `shared` because the invoice links back to its payment. */
export const paymentPath = (id: string): string => `${PAYMENTS_PATH}/${encodeURIComponent(id)}`;
