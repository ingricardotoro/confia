/** The path of the invoicing area. It has one view today, the CAI ranges, so the area's own address leads to it. */
export const INVOICING_PATH = "/invoicing";

export const INVOICING_PATHS = {
  caiRanges: `${INVOICING_PATH}/cai-ranges`,
} as const;

/** The address of one CAI range. The id is encoded, so it can never change the path. */
export const caiRangePath = (id: string): string => `${INVOICING_PATHS.caiRanges}/${encodeURIComponent(id)}`;
