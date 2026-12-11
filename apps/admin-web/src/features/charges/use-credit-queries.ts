import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ApplyCreditRequest } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import {
  applyStudentCredit,
  getStudentCredit,
  listCreditApplications,
  type CreditApplicationRecord,
} from "../../shared/api/payment-credit-operations.ts";
import { paymentCreditKeys, paymentsReadKeys } from "../../shared/query-keys/payment-credit-keys.ts";
import { statementKeys, studentChargeKeys } from "./charges-keys.ts";

/** Applications per page of the history: the server pages them and the size is the screen's. */
export const CREDIT_HISTORY_SIZE = 10;

/**
 * The credit of one student per currency with the preview of the charges that would receive it, as the server computed it for this moment. A read, never
 * optimistic and never kept apart from the cache. Nothing is read until the student is known and the person may read the payments.
 */
export function useStudentCredit(studentId: string | undefined, enabled: boolean) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: paymentCreditKeys.balance(studentId ?? ""),
    queryFn: () => send((token) => getStudentCredit(token, studentId ?? "")),
    enabled: enabled && studentId !== undefined,
  });
}

/** One page of the applications of the student, newest first, as the server pages them. The page on screen stays until the next arrives. */
export function useCreditApplications(studentId: string | undefined, page: number, enabled: boolean) {
  const send = useAuthorizedSend();
  const params = { page, size: CREDIT_HISTORY_SIZE };
  return useQuery({
    queryKey: paymentCreditKeys.applicationList(studentId ?? "", params),
    queryFn: () => send((token) => listCreditApplications(token, { ...params, studentId: studentId ?? "" })),
    enabled: enabled && studentId !== undefined,
    placeholderData: keepPreviousData,
  });
}

export interface ApplyCreditVariables {
  readonly body: ApplyCreditRequest;
  readonly idempotencyKey: string;
}

/** The answers after which the preview on screen is out of date: nothing is left to apply, or the student is no longer there. */
const STALE_CODES: ReadonlySet<string> = new Set(["nothing-to-apply", "resource-not-found"]);

/**
 * The application of the credit. It moves money (it allocates existing payments to open charges), so nothing is optimistic and the `Idempotency-Key` of
 * the intent travels with every try. When the server confirms, everything derived from the allocations is read again: the payments (their detail and lists),
 * the credit and its history, the charges of the student (what each owes now) and every statement. The dashboard indicators have no query of their own yet;
 * when they do, their prefix is invalidated here too. When the server says nothing is left to apply, the same reads happen, so the screen says what is true.
 */
export function useApplyStudentCredit() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CreditApplicationRecord, Error, ApplyCreditVariables>({
    mutationFn: ({ body, idempotencyKey }) => send((token) => applyStudentCredit(token, body, idempotencyKey)),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all }),
        queryClient.invalidateQueries({ queryKey: statementKeys.all }),
        queryClient.invalidateQueries({ queryKey: studentChargeKeys.all }),
      ]);
    },
    onError: async (error) => {
      if (error instanceof ApiFailure && error.result.kind === "problem" && STALE_CODES.has(error.result.problem.code)) {
        await queryClient.invalidateQueries({ queryKey: paymentCreditKeys.all });
      }
    },
  });
}
