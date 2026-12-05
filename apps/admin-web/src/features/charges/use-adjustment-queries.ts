import { keepPreviousData, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { AdjustmentRejectBody, AdjustmentRequestBody } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import {
  approveAdjustment,
  getAdjustment,
  listAdjustments,
  rejectAdjustment,
  requestAdjustment,
  type Adjustment,
  type AdjustmentListParams,
} from "../../shared/api/adjustment-operations.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import { adjustmentKeys, statementKeys, studentChargeKeys } from "./charges-keys.ts";

/** One page of requests, as the server pages, filters and orders it. A read, never optimistic. The page on screen stays until the next arrives. */
export function useAdjustmentList(params: AdjustmentListParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: adjustmentKeys.list(params),
    queryFn: () => send((token) => listAdjustments(token, params)),
    placeholderData: keepPreviousData,
  });
}

/** One request with its decision, when it has one. */
export function useAdjustmentDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: adjustmentKeys.detail(id),
    queryFn: () => send((token) => getAdjustment(token, id)),
  });
}

/** The answers after which what is on screen is out of date: the request was decided or expired by someone else, or it does not exist. */
const STALE_REQUEST_CODES: ReadonlySet<string> = new Set(["adjustment-already-decided", "approval-expired", "resource-not-found"]);
/** The answers that say the charge is no longer what the list showed (a payment or another adjustment changed what is outstanding, or it was voided). */
const STALE_CHARGE_CODES: ReadonlySet<string> = new Set(["adjustment-exceeds-balance", "charge-not-adjustable"]);

/** When the server says the screen is out of date, reads again what is stale so the screen says what is true. */
async function refreshAfterRefusal(queryClient: QueryClient, error: Error): Promise<void> {
  if (!(error instanceof ApiFailure) || error.result.kind !== "problem") return;
  const { code } = error.result.problem;
  await Promise.all([
    ...(STALE_REQUEST_CODES.has(code) || STALE_CHARGE_CODES.has(code) ? [queryClient.invalidateQueries({ queryKey: adjustmentKeys.all })] : []),
    ...(STALE_CHARGE_CODES.has(code) ? [queryClient.invalidateQueries({ queryKey: studentChargeKeys.all })] : []),
  ]);
}

/** The request of an adjustment. It books nothing (a pending request does not touch the ledger), so only the requests are read again. */
export function useRequestAdjustment() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<Adjustment, Error, { readonly body: AdjustmentRequestBody; readonly idempotencyKey: string }>({
    mutationFn: ({ body, idempotencyKey }) => send((token) => requestAdjustment(token, body, idempotencyKey)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: adjustmentKeys.all });
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export interface DecisionVariables<Body> {
  readonly id: string;
  readonly body: Body;
  readonly idempotencyKey: string;
}

/**
 * What the two decisions have in common. Neither is optimistic and both carry the `Idempotency-Key` of the intent. An approval moves money (the server
 * posts the adjustment in the ledger and the balance of the charge drops), so when it is confirmed everything derived from the ledger is read again: the
 * requests, every list of charges (their outstanding and adjusted amounts) and every statement of account (the new line). The balance and the dashboard
 * indicators have no query of their own yet; when they do, their prefixes are invalidated here too. A rejection only changes the request.
 */
function useDecision<Body>(operation: (token: string, variables: DecisionVariables<Body>) => ReturnType<typeof approveAdjustment>, movesMoney: boolean) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<Adjustment, Error, DecisionVariables<Body>>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: adjustmentKeys.all }),
        ...(movesMoney ? [queryClient.invalidateQueries({ queryKey: studentChargeKeys.all }), queryClient.invalidateQueries({ queryKey: statementKeys.all })] : []),
      ]);
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export const useApproveAdjustment = () => useDecision<undefined>((token, { id, idempotencyKey }) => approveAdjustment(token, id, idempotencyKey), true);

export const useRejectAdjustment = () => useDecision<AdjustmentRejectBody>((token, { id, body, idempotencyKey }) => rejectAdjustment(token, id, body, idempotencyKey), false);
