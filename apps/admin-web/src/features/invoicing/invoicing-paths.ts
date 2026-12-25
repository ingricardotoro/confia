/** The path of the invoicing area. It has one view today, the CAI ranges, so the area's own address leads to it. */
export const INVOICING_PATH = "/invoicing";

export const INVOICING_PATHS = {
  caiRanges: `${INVOICING_PATH}/cai-ranges`,
  /** The registration of a CAI range, a screen of its own. Its static segment wins over the id of a range below the list. */
  newCaiRange: `${INVOICING_PATH}/cai-ranges/new`,
  /** The inbox of requests to void an invoice. */
  voidRequests: `${INVOICING_PATH}/void-requests`,
} as const;

/** The address of one CAI range. The id is encoded, so it can never change the path. */
export const caiRangePath = (id: string): string => `${INVOICING_PATHS.caiRanges}/${encodeURIComponent(id)}`;

/**
 * What the registration leaves in the history entry of the detail it opens, so the detail can say that the range was just registered. It is in the
 * entry and not in the address: a shared link never repeats the announcement.
 */
export const CAI_RANGE_REGISTERED_STATE = { caiRangeRegistered: true } as const;

/** The address of one request to void an invoice. The id is encoded, so it can never change the path. */
export const voidRequestPath = (id: string): string => `${INVOICING_PATHS.voidRequests}/${encodeURIComponent(id)}`;
