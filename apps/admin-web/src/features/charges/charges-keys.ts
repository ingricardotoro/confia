export { statementKeys, studentChargeKeys } from "../../shared/query-keys/charge-read-keys.ts";

/**
 * Query keys of the charges plans, general to specific, so a prefix invalidates what it covers: every plan, every
 * listing, one listing, every detail, one detail. Nothing writes a literal key inline.
 */
export const chargePlanKeys = {
  all: ["charges", "plans"] as const,
  lists: () => [...chargePlanKeys.all, "list"] as const,
  list: (params: object) => [...chargePlanKeys.lists(), params] as const,
  details: () => [...chargePlanKeys.all, "detail"] as const,
  detail: (id: string) => [...chargePlanKeys.details(), id] as const,
};

/**
 * Query keys of the accrual engine, general to specific, so a prefix invalidates what it covers: everything the engine
 * shows, the periods of one plan, every list of runs, one list, every run, one run with the page of its items. The preview
 * is a request that writes nothing and is not cached, so it has no key.
 */
export const accrualKeys = {
  all: ["charges", "accrual"] as const,
  periods: (planId: string) => [...accrualKeys.all, "periods", planId] as const,
  runs: () => [...accrualKeys.all, "runs"] as const,
  runLists: () => [...accrualKeys.runs(), "list"] as const,
  runList: (params: object) => [...accrualKeys.runLists(), params] as const,
  runDetails: () => [...accrualKeys.runs(), "detail"] as const,
  runDetail: (id: string, params: object) => [...accrualKeys.runDetails(), id, params] as const,
};

/** Query keys of the integrity check, general to specific: every read, every list, one list, the latest run, every run, one run. */
export const integrityKeys = {
  all: ["charges", "integrity"] as const,
  lists: () => [...integrityKeys.all, "list"] as const,
  list: (params: object) => [...integrityKeys.lists(), params] as const,
  latest: () => [...integrityKeys.all, "latest"] as const,
  details: () => [...integrityKeys.all, "detail"] as const,
  detail: (runId: string) => [...integrityKeys.details(), runId] as const,
};

/**
 * Query keys of the manual charge requests, general to specific, so a prefix invalidates what it covers: every request, every list, one list, every
 * detail, one detail. Requesting, approving and rejecting invalidate the `all` prefix; an approval also reads again the charges and the statements.
 */
export const manualChargeKeys = {
  all: ["charges", "manual-requests"] as const,
  lists: () => [...manualChargeKeys.all, "list"] as const,
  list: (params: object) => [...manualChargeKeys.lists(), params] as const,
  details: () => [...manualChargeKeys.all, "detail"] as const,
  detail: (id: string) => [...manualChargeKeys.details(), id] as const,
};

/**
 * Query keys of the adjustment requests, general to specific, so a prefix invalidates what it covers: every request, every list, one list, every
 * detail, one detail. Requesting, approving and rejecting invalidate the `all` prefix; an approval also reads again the charges and the statements.
 */
export const adjustmentKeys = {
  all: ["charges", "adjustment-requests"] as const,
  lists: () => [...adjustmentKeys.all, "list"] as const,
  list: (params: object) => [...adjustmentKeys.lists(), params] as const,
  details: () => [...adjustmentKeys.all, "detail"] as const,
  detail: (id: string) => [...adjustmentKeys.details(), id] as const,
};
