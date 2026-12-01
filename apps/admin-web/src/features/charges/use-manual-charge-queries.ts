import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ManualChargeRejectBody, ManualChargeRequestBody } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import {
  approveManualCharge,
  getManualCharge,
  listManualCharges,
  rejectManualCharge,
  requestManualCharge,
  type ManualCharge,
  type ManualChargeListParams,
} from "../../shared/api/manual-charge-operations.ts";
import { manualChargeKeys, statementKeys, studentChargeKeys } from "./charges-keys.ts";

/** One page of requests, as the server pages, filters and orders it. A read, never optimistic. The page on screen stays until the next arrives. */
export function useManualChargeList(params: ManualChargeListParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: manualChargeKeys.list(params),
    queryFn: () => send((token) => listManualCharges(token, params)),
    placeholderData: keepPreviousData,
  });
}

/** One request with its decision, when it has one. */
export function useManualChargeDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: manualChargeKeys.detail(id),
    queryFn: () => send((token) => getManualCharge(token, id)),
  });
}

/** The answers after which what is on screen is out of date: the request was decided or expired by someone else, or it does not exist. */
const STALE_CODES: ReadonlySet<string> = new Set(["manual-charge-already-decided", "approval-expired", "manual-charge-terms-changed", "resource-not-found"]);

export interface DecisionVariables<Body> {
  readonly id: string;
  readonly body: Body;
  readonly idempotencyKey: string;
}

/** The request of a manual charge. It books nothing (a pending request is not a charge), so only the requests are read again. */
export function useRequestManualCharge() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<ManualCharge, Error, { readonly body: ManualChargeRequestBody; readonly idempotencyKey: string }>({
    mutationFn: ({ body, idempotencyKey }) => send((token) => requestManualCharge(token, body, idempotencyKey)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: manualChargeKeys.all });
    },
  });
}

/**
 * What the two decisions have in common. Neither is optimistic and both carry the `Idempotency-Key` of the intent. An approval moves money (the server
 * creates the charge and posts it in the ledger), so when it is confirmed everything derived from the ledger is read again: the requests, every list of
 * charges (the new `MANUAL` charge) and every statement of account. The balance and the dashboard indicators have no query of their own yet; when they
 * do, their prefixes are invalidated here too. A rejection only changes the request. When the server says the request is no longer what the screen
 * showed, the requests are read again so the screen says what is true.
 */
function useDecision<Body>(operation: (token: string, variables: DecisionVariables<Body>) => ReturnType<typeof approveManualCharge>, movesMoney: boolean) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<ManualCharge, Error, DecisionVariables<Body>>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: manualChargeKeys.all }),
        ...(movesMoney ? [queryClient.invalidateQueries({ queryKey: studentChargeKeys.all }), queryClient.invalidateQueries({ queryKey: statementKeys.all })] : []),
      ]);
    },
    onError: async (error) => {
      if (error instanceof ApiFailure && error.result.kind === "problem" && STALE_CODES.has(error.result.problem.code)) {
        await queryClient.invalidateQueries({ queryKey: manualChargeKeys.all });
      }
    },
  });
}

export const useApproveManualCharge = () => useDecision<undefined>((token, { id, idempotencyKey }) => approveManualCharge(token, id, idempotencyKey), true);

export const useRejectManualCharge = () =>
  useDecision<ManualChargeRejectBody>((token, { id, body, idempotencyKey }) => rejectManualCharge(token, id, body, idempotencyKey), false);
