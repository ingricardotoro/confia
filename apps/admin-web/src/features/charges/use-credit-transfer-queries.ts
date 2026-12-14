import { keepPreviousData, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { CreditTransferReasonBody, CreditTransferRequestBody } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import {
  approveCreditTransfer,
  listCreditSiblings,
  listCreditTransfers,
  rejectCreditTransfer,
  requestCreditTransfer,
  type CreditTransferRecord,
} from "../../shared/api/payment-credit-transfer-operations.ts";
import { paymentsReadKeys } from "../../shared/query-keys/payment-credit-keys.ts";
import { creditTransferKeys } from "../../shared/query-keys/payment-credit-transfer-keys.ts";
import { statementKeys, studentChargeKeys } from "./charges-keys.ts";
import { TRANSFER_LIST_SIZE } from "./credit-transfer-model.ts";

/**
 * The siblings of a student with what each owes per currency, as the server reads it now. A read, never optimistic and never kept apart from the cache.
 * Nothing is read until the student is known and the person may read the payments.
 */
export function useCreditSiblings(studentId: string | undefined, enabled: boolean) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: creditTransferKeys.siblingList(studentId ?? ""),
    queryFn: () => send((token) => listCreditSiblings(token, studentId ?? "")),
    enabled: enabled && studentId !== undefined,
  });
}

/** One page of the transfers of the student (given or received), newest first, as the server pages them. The page on screen stays until the next arrives. */
export function useCreditTransfers(studentId: string | undefined, page: number, enabled: boolean) {
  const send = useAuthorizedSend();
  const params = { page, size: TRANSFER_LIST_SIZE };
  return useQuery({
    queryKey: creditTransferKeys.list(studentId ?? "", params),
    queryFn: () => send((token) => listCreditTransfers(token, { ...params, studentId: studentId ?? "" })),
    enabled: enabled && studentId !== undefined,
    placeholderData: keepPreviousData,
  });
}

/** The answers after which what is on screen is out of date: the request was decided or expired by someone else, the credit or the debt changed, or it is gone. */
const STALE_CODES: ReadonlySet<string> = new Set([
  "credit-transfer-already-decided",
  "approval-expired",
  "transfer-exceeds-available",
  "not-a-sibling",
  "resource-not-found",
]);

/** When the server says the screen is out of date, reads again what is stale (the credit, the siblings and the requests) so the screen says what is true. */
async function refreshAfterRefusal(queryClient: QueryClient, error: Error): Promise<void> {
  if (!(error instanceof ApiFailure) || error.result.kind !== "problem" || !STALE_CODES.has(error.result.problem.code)) return;
  await queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all });
}

export interface RequestTransferVariables {
  readonly body: CreditTransferRequestBody;
  readonly idempotencyKey: string;
}

/**
 * The request of a transfer. It books nothing (a pending request does not touch the ledger or the charges), so only the requests are read again. Nothing is
 * optimistic and the `Idempotency-Key` of the intent travels with every try.
 */
export function useRequestCreditTransfer() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CreditTransferRecord, Error, RequestTransferVariables>({
    mutationFn: ({ body, idempotencyKey }) => send((token) => requestCreditTransfer(token, body, idempotencyKey)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: creditTransferKeys.all });
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export interface TransferDecisionVariables<Body> {
  readonly id: string;
  readonly body: Body;
  readonly idempotencyKey: string;
}

/**
 * What the two decisions have in common. Neither is optimistic and both carry the `Idempotency-Key` of the intent. An approval moves money (the server posts
 * the transfer in the ledger and applies the amount to the charges of the sibling at once), so when it is confirmed everything derived from the ledger is read
 * again: the payments (their allocations), the credit of both students, the siblings and the requests (all below the payments prefix), every list of charges
 * (what each owes now) and every statement of account. The dashboard indicators have no query of their own yet; when they do, their prefix is invalidated
 * here too. A rejection only changes the request.
 */
function useDecision<Body>(operation: (token: string, variables: TransferDecisionVariables<Body>) => ReturnType<typeof approveCreditTransfer>, movesMoney: boolean) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CreditTransferRecord, Error, TransferDecisionVariables<Body>>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: async () => {
      await Promise.all(
        movesMoney
          ? [
              queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all }),
              queryClient.invalidateQueries({ queryKey: statementKeys.all }),
              queryClient.invalidateQueries({ queryKey: studentChargeKeys.all }),
            ]
          : [queryClient.invalidateQueries({ queryKey: creditTransferKeys.all })],
      );
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export const useApproveCreditTransfer = () => useDecision<undefined>((token, { id, idempotencyKey }) => approveCreditTransfer(token, id, idempotencyKey), true);

export const useRejectCreditTransfer = () =>
  useDecision<CreditTransferReasonBody>((token, { id, body, idempotencyKey }) => rejectCreditTransfer(token, id, body, idempotencyKey), false);
