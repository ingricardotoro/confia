import { keepPreviousData, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import type { RequestInvoiceVoidRequest } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import {
  approveInvoiceVoid,
  getInvoiceVoidRequest,
  listInvoiceVoidRequests,
  rejectInvoiceVoid,
  requestInvoiceVoid,
  type InvoiceVoidListParams,
  type InvoiceVoidRequest,
} from "../../shared/api/invoice-void-operations.ts";
import { invoiceKeys, invoiceVoidKeys } from "../../shared/query-keys/invoice-keys.ts";
import { paymentsReadKeys } from "../../shared/query-keys/payment-credit-keys.ts";
import { INVOICE_VOID_STALE_CODES } from "./invoice-void-failure.ts";

/** One page of requests, as the server pages, filters and orders it. A read, never optimistic. The page on screen stays until the next arrives. */
export function useInvoiceVoidList(params: InvoiceVoidListParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: invoiceVoidKeys.list(params),
    queryFn: () => send((token) => listInvoiceVoidRequests(token, params)),
    placeholderData: keepPreviousData,
  });
}

/** One request with its derived status and its decision, when it has one. */
export function useInvoiceVoidDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: invoiceVoidKeys.detail(id),
    queryFn: () => send((token) => getInvoiceVoidRequest(token, id)),
  });
}

/** When the server says the screen is out of date, reads again what is stale (the invoices, with their request, and the requests) so the screen says what is true. */
async function refreshAfterRefusal(queryClient: QueryClient, error: Error): Promise<void> {
  if (!(error instanceof ApiFailure) || error.result.kind !== "problem" || !INVOICE_VOID_STALE_CODES.has(error.result.problem.code)) return;
  await Promise.all([queryClient.invalidateQueries({ queryKey: invoiceKeys.all }), queryClient.invalidateQueries({ queryKey: invoiceVoidKeys.all })]);
}

export interface RequestInvoiceVoidVariables {
  readonly invoiceId: string;
  readonly body: RequestInvoiceVoidRequest;
  readonly idempotencyKey: string;
}

/**
 * The request to void an invoice. It changes nothing in the invoice or the ledger (a pending request is a record of the person's words), so only what shows
 * the request is read again: the invoices (the detail carries its latest request, the lists) and the requests (the inbox has a new one). Nothing is
 * optimistic and the `Idempotency-Key` of the intent travels with every try.
 */
export function useRequestInvoiceVoid() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<InvoiceVoidRequest, Error, RequestInvoiceVoidVariables>({
    mutationFn: ({ invoiceId, body, idempotencyKey }) => send((token) => requestInvoiceVoid(token, invoiceId, body, idempotencyKey)),
    onSuccess: async () => {
      await Promise.all([queryClient.invalidateQueries({ queryKey: invoiceKeys.all }), queryClient.invalidateQueries({ queryKey: invoiceVoidKeys.all })]);
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export interface InvoiceVoidDecisionVariables {
  readonly id: string;
  readonly idempotencyKey: string;
}

/**
 * What the two decisions have in common: neither is optimistic and both carry the `Idempotency-Key` of the intent. An approval changes a fiscal document (the
 * invoice becomes voided, its number consumed) and frees its payment to be invoiced again or reversed, so when it is confirmed the invoices, the requests and
 * the payments (whose detail looks up the invoice and offers the reversal) are read again. It posts nothing to the ledger, so the statements, the charges
 * and the cashbox are not read again. A rejection only changes the request and the request that the invoice shows.
 */
function useDecision(operation: (token: string, variables: InvoiceVoidDecisionVariables) => ReturnType<typeof approveInvoiceVoid>, freesThePayment: boolean) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<InvoiceVoidRequest, Error, InvoiceVoidDecisionVariables>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: invoiceKeys.all }),
        queryClient.invalidateQueries({ queryKey: invoiceVoidKeys.all }),
        ...(freesThePayment ? [queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all })] : []),
      ]);
    },
    onError: (error) => refreshAfterRefusal(queryClient, error),
  });
}

export const useApproveInvoiceVoid = () => useDecision((token, { id, idempotencyKey }) => approveInvoiceVoid(token, id, idempotencyKey), true);

export const useRejectInvoiceVoid = () => useDecision((token, { id, idempotencyKey }) => rejectInvoiceVoid(token, id, idempotencyKey), false);
