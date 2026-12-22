import type { CaiRangeResponseOutput } from "@confia/contracts/admin";

/** One emission point the person may issue from: the active range of invoices that numbers its documents. */
export interface EmissionPoint {
  /** The id of the range, which is what the select holds. */
  readonly value: string;
  readonly establishmentCode: string;
  readonly emissionPointCode: string;
  readonly cai: string;
}

/**
 * The emission points offered to issue an invoice: the ranges the server says are active and number invoices. The API filters by status but not by document
 * type, so the type is read from what the server sent; nothing else is judged here (the server refuses a range that is not usable).
 */
export function emissionPointsOf(ranges: readonly CaiRangeResponseOutput[]): readonly EmissionPoint[] {
  return ranges
    .filter((range) => range.status === "active" && range.documentType === "invoice")
    .map((range) => ({ value: range.id, establishmentCode: range.establishmentCode, emissionPointCode: range.emissionPointCode, cai: range.cai }));
}
