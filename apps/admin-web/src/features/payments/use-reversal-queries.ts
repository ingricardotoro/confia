import { keepPreviousData, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { ReversalReasonBody } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import {
  approvePaymentReversal,
  getPaymentReversal,
  listPaymentReversals,
  rejectPaymentReversal,
  requestPaymentReversal,
  type PaymentReversal,
  type PaymentReversalListParams,
} from "../../shared/api/payment-reversal-operations.ts";
import { cashboxKeys } from "../../shared/query-keys/cashbox-keys.ts";
import { statementKeys, studentChargeKeys } from "../../shared/query-keys/charge-read-keys.ts";
import { paymentKeys, paymentReversalKeys } from "./payments-keys.ts";

/** One page of requests, as the server pages, filters and orders it. A read, never optimistic. The page on screen stays until the next arrives. */
export function usePaymentReversalList(params: PaymentReversalListParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: paymentReversalKeys.list(params),
    queryFn: () => send((token) => listPaymentReversals(token, params)),
    placeholderData: keepPreviousData,
  });
}

/** One request with its decision, when it has one. */
export function usePaymentReversalDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: paymentReversalKeys.detail(id),
    queryFn: () => send((token) => getPaymentReversal(token, id)),
  });
}

/** The answers after which what is on screen is out of date: the request was decided or expired by someone else, the payment changed, or it does not exist. */
const STALE_CODES: ReadonlySet<string> = new Set([
  "payment-reversal-already-decided",
  "payment-reversal-pending",
  "payment-not-reversible",
  "approval-expired",
  "cash-session-not-open",
  "resource-not-found",
]);

/** When the server says the screen is out of date, reads again what is stale (the payments, with their requests, and the cashbox) so the screen says what is true. */
async function refreshAfterRefusal(queryClient: QueryClient, error: Error): Promise<void> {
  if (!(error instanceof ApiFailure) || error.result.kind !== "problem" || !STALE_CODES.has(error.result.problem.code)) return;
  await Promise.all([queryClient.invalidateQueries({ queryKey: paymentKeys.all }), queryClient.invalidateQueries({ queryKey: cashboxKeys.all })]);
}

export interface RequestReversalVariables {
  readonly paymentId: string;
  readonly body: ReversalReasonBody;
  readonly idempotencyKey: string;
}

/**
 * The request of a reversal. It books nothing (a pending request does not touch the ledger or the cashbox), so only the payments are read again: the
 * payment shows the request in force and the requests have a new one. Nothing is optimistic and the `Idempotency-Key` of the intent travels with every try.
 */
export function useRequestPaymentReversal() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<PaymentReversal, Error, RequestReversalVariables>({
    mutationFn: ({ paymentId, body, idempotencyKey }) => send((token) => requestPaymentReversal(token, paymentId, body, idempotencyKey)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: paymentKeys.all });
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
 * posts the reversal in the ledger, takes the cash out of its open session and the payment becomes reversed), so when it is confirmed everything derived
 * from the ledger is read again: the payments and their requests (the detail, the lists), every list of charges (what each owes again), every statement of
 * account (the reversal line and the balance) and the cashbox (the expected cash that dropped). The dashboard indicators have no query of their own yet;
 * when they do, their prefix is invalidated here too. A rejection only changes the request and the request in force of the payment.
 */
function useDecision<Body>(operation: (token: string, variables: DecisionVariables<Body>) => ReturnType<typeof approvePaymentReversal>, movesMoney: boolean) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<PaymentReversal, Error, DecisionVariables<Body>>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: paymentKeys.all }),
        ...(movesMoney
          ? [
              queryClient.invalidateQueries({ queryKey: statementKeys.all }),
              queryClient.invalidateQueries({ queryKey: studentChargeKeys.all }),
              queryClient.invalidateQueries({ queryKey: cashboxKeys.all }),
            ]
          : []),
      ]);
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export const useApprovePaymentReversal = () => useDecision<undefined>((token, { id, idempotencyKey }) => approvePaymentReversal(token, id, idempotencyKey), true);

export const useRejectPaymentReversal = () =>
  useDecision<ReversalReasonBody>((token, { id, body, idempotencyKey }) => rejectPaymentReversal(token, id, body, idempotencyKey), false);
