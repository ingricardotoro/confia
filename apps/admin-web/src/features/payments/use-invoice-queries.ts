import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { IssueInvoiceRequest } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import { issueInvoice, listCaiRanges, listInvoices, type Invoice } from "../../shared/api/invoicing-operations.ts";
import { caiRangeReadKeys, invoiceKeys } from "../../shared/query-keys/invoice-keys.ts";
import { paymentKeys } from "./payments-keys.ts";

/**
 * The invoices of a payment, paged by the server: at most one is in force (issued or credited), and each void leaves a voided one behind, so the page is
 * the widest the server allows and the container picks the one in force (invoicing-invoice-voids cut). Nothing is
 * read until the container says the payment is confirmed and the person may read invoices. A cashier is shown only the invoices of the payments it registered.
 */
export const paymentInvoiceParams = (paymentId: string) => ({ page: 0, size: 200, paymentId }) as const;

export function usePaymentInvoice(paymentId: string, enabled: boolean) {
  const send = useAuthorizedSend();
  const params = paymentInvoiceParams(paymentId);
  return useQuery({
    queryKey: invoiceKeys.list(params),
    queryFn: () => send((token) => listInvoices(token, params)),
    enabled,
  });
}

/**
 * The active ranges of the institution, one page of the most the server gives (the active ranges are one per establishment, emission point and document
 * type, so they are few). The API has no filter by document type: the ranges that number invoices are told apart by the container, from what the server sent.
 */
export const ACTIVE_RANGES_PARAMS = { page: 0, size: 200, status: "active" } as const;

export function useActiveCaiRanges(enabled: boolean) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: caiRangeReadKeys.list(ACTIVE_RANGES_PARAMS),
    queryFn: () => send((token) => listCaiRanges(token, ACTIVE_RANGES_PARAMS)),
    enabled,
  });
}

/** What a failed issuance leaves out of date on screen: the payment may already have an invoice, or the range that numbered it changed. */
const STALE_CODES: ReadonlySet<string> = new Set([
  "payment-already-invoiced",
  "payment-not-invoiceable",
  "no-active-cai-range",
  "cai-range-exhausted",
  "cai-range-deadline-passed",
  "resource-not-found",
]);

export interface IssueInvoiceVariables {
  readonly body: IssueInvoiceRequest;
  readonly idempotencyKey: string;
}

/**
 * The issuance of an invoice. It takes a correlative that is never given back, so nothing is optimistic and the `Idempotency-Key` of the person's intent
 * travels with every try of it. It moves no money (the ledger is untouched), but it changes what the payment shows, the invoices and the consumption of
 * the range, so when the server confirms those are read again before the mutation resolves: the payments (the detail and the lists, where a reversal
 * is now refused), the invoices (the lookup of the payment and the lists) and the CAI ranges (their consumption). When the server says the payment or
 * the range is no longer as the screen assumed, the same read happens.
 */
export function useIssueInvoice() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: paymentKeys.all }),
      queryClient.invalidateQueries({ queryKey: invoiceKeys.all }),
      queryClient.invalidateQueries({ queryKey: caiRangeReadKeys.all }),
    ]);
  return useMutation<Invoice, Error, IssueInvoiceVariables>({
    mutationFn: ({ body, idempotencyKey }) => send((token) => issueInvoice(token, body, idempotencyKey)),
    onSuccess: async () => {
      await refresh();
    },
    onError: async (error) => {
      if (error instanceof ApiFailure && error.result.kind === "problem" && STALE_CODES.has(error.result.problem.code)) await refresh();
    },
  });
}
