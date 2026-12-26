/** The path of the reports area. It has one report today, the continuity of the fiscal correlatives, so the area's own address leads to it. */
export const REPORTS_PATH = "/reports";

export const REPORTS_PATHS = {
  sequenceContinuity: `${REPORTS_PATH}/sequence-continuity`,
} as const;

/** The address of the continuity of one CAI range. The id is encoded, so it can never change the path. */
export const sequenceContinuityRangePath = (id: string): string => `${REPORTS_PATHS.sequenceContinuity}/${encodeURIComponent(id)}`;
