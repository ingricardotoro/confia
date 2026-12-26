import type { RangeContinuity } from "./reporting-types.ts";

/**
 * What a range has not consumed, named as the slice note names it: a pending or active range still has numbers it can issue («disponibles»), while a
 * suspended, expired or exhausted range will not issue them, so they are «no utilizados», reported apart and never a gap. The count is the server's.
 */
export type Leftover = { readonly kind: "available" | "unused"; readonly count: number };

export function leftoverOf(range: RangeContinuity): Leftover {
  return range.status === "pending" || range.status === "active"
    ? { kind: "available", count: range.availableNumbers }
    : { kind: "unused", count: range.unusedNumbers };
}
