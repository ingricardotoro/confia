import { keepPreviousData, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { CreditRefundReasonBody, CreditRefundRequestBody, CreditRefundTransferBody } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import { getStudentGuardians } from "../../shared/api/guardian-operations.ts";
import {
  approveCreditRefund,
  cancelCreditRefund,
  deliverCreditRefundByTransfer,
  deliverCreditRefundInCash,
  listCreditRefunds,
  rejectCreditRefund,
  requestCreditRefund,
  type CreditRefundRecord,
} from "../../shared/api/payment-credit-refund-operations.ts";
import { cashboxKeys } from "../../shared/query-keys/cashbox-keys.ts";
import { paymentsReadKeys } from "../../shared/query-keys/payment-credit-keys.ts";
import { creditRefundKeys } from "../../shared/query-keys/payment-credit-refund-keys.ts";
import { statementKeys, studentChargeKeys } from "./charges-keys.ts";
import { REFUND_LIST_SIZE } from "./credit-refund-model.ts";

/**
 * The guardians of a student, as the server reads their current links now: the people a refund can go to. A read, never optimistic and never kept apart from
 * the cache, asked only when the dialog of the request opens (and the person may be refused: it needs `guardians:read`, which the dialog tells).
 */
export function useRefundGuardians(studentId: string | undefined, enabled: boolean) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: creditRefundKeys.guardianList(studentId ?? ""),
    queryFn: () => send((token) => getStudentGuardians(token, studentId ?? "")),
    enabled: enabled && studentId !== undefined,
  });
}

/** One page of the refunds of the student, newest first, as the server pages them. The page on screen stays until the next arrives. */
export function useCreditRefunds(studentId: string | undefined, page: number, enabled: boolean) {
  const send = useAuthorizedSend();
  const params = { page, size: REFUND_LIST_SIZE };
  return useQuery({
    queryKey: creditRefundKeys.list(studentId ?? "", params),
    queryFn: () => send((token) => listCreditRefunds(token, { ...params, studentId: studentId ?? "" })),
    enabled: enabled && studentId !== undefined,
    placeholderData: keepPreviousData,
  });
}

/** The answers after which what is on screen is out of date: the credit changed, the request was decided, cancelled or delivered by someone else, or it is gone. */
const STALE_CODES: ReadonlySet<string> = new Set([
  "credit-refund-already-decided",
  "credit-refund-not-approved",
  "approval-expired",
  "refund-exceeds-available",
  "not-a-guardian-of-student",
  "resource-not-found",
]);

/** The answers about the cash of the cashier, after which their open session is what is stale. */
const CASH_CODES: ReadonlySet<string> = new Set(["cash-session-not-open", "cash-expected-negative"]);

/** When the server says the screen is out of date, reads again what is stale (the credit, the refunds and, for the cash, the cashbox) so the screen says what is true. */
async function refreshAfterRefusal(queryClient: QueryClient, error: Error): Promise<void> {
  if (!(error instanceof ApiFailure) || error.result.kind !== "problem") return;
  const { code } = error.result.problem;
  if (STALE_CODES.has(code)) await queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all });
  else if (CASH_CODES.has(code)) await queryClient.invalidateQueries({ queryKey: cashboxKeys.all });
}

export interface RequestRefundVariables {
  readonly body: CreditRefundRequestBody;
  readonly idempotencyKey: string;
}

/**
 * The request of a refund. It books and reserves nothing (a pending request does not touch the ledger, the credit or the cash), so only the requests are read
 * again. Nothing is optimistic and the `Idempotency-Key` of the intent travels with every try.
 */
export function useRequestCreditRefund() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CreditRefundRecord, Error, RequestRefundVariables>({
    mutationFn: ({ body, idempotencyKey }) => send((token) => requestCreditRefund(token, body, idempotencyKey)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: creditRefundKeys.all });
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export interface RefundDecisionVariables<Body> {
  readonly id: string;
  readonly body: Body;
  readonly idempotencyKey: string;
}

/** What each write changes, so the screen reads again exactly what it makes stale. */
type Effect = "request-only" | "credit" | "ledger" | "ledger-and-cash";

/**
 * What the writes on a request have in common. None is optimistic and all carry the `Idempotency-Key` of the intent. A rejection only changes the request. An
 * approval and a cancellation move the reservation of the credit (no entry yet), so everything the payments read is read again: the credit of the student,
 * their payments and the requests. A delivery moves money (the server posts the `REFUND` entry and, for cash, the `refund_out` movement of the session), so
 * on top of that every list of charges, every statement of account and, for cash, the cashbox are read again. The dashboard indicators have no query of their
 * own yet; when they do, their prefix is invalidated here too.
 */
function useWrite<Body>(operation: (token: string, variables: RefundDecisionVariables<Body>) => ReturnType<typeof approveCreditRefund>, effect: Effect) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CreditRefundRecord, Error, RefundDecisionVariables<Body>>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: async () => {
      await Promise.all(
        effect === "request-only"
          ? [queryClient.invalidateQueries({ queryKey: creditRefundKeys.all })]
          : [
              queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all }),
              ...(effect === "credit"
                ? []
                : [queryClient.invalidateQueries({ queryKey: statementKeys.all }), queryClient.invalidateQueries({ queryKey: studentChargeKeys.all })]),
              ...(effect === "ledger-and-cash" ? [queryClient.invalidateQueries({ queryKey: cashboxKeys.all })] : []),
            ],
      );
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export const useApproveCreditRefund = () => useWrite<undefined>((token, { id, idempotencyKey }) => approveCreditRefund(token, id, idempotencyKey), "credit");

export const useRejectCreditRefund = () =>
  useWrite<CreditRefundReasonBody>((token, { id, body, idempotencyKey }) => rejectCreditRefund(token, id, body, idempotencyKey), "request-only");

export const useCancelCreditRefund = () =>
  useWrite<CreditRefundReasonBody>((token, { id, body, idempotencyKey }) => cancelCreditRefund(token, id, body, idempotencyKey), "credit");

export const useDeliverCreditRefundInCash = () =>
  useWrite<undefined>((token, { id, idempotencyKey }) => deliverCreditRefundInCash(token, id, idempotencyKey), "ledger-and-cash");

export const useDeliverCreditRefundByTransfer = () =>
  useWrite<CreditRefundTransferBody>((token, { id, body, idempotencyKey }) => deliverCreditRefundByTransfer(token, id, body, idempotencyKey), "ledger");
