import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { IssueCreditNoteRequest } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import { getCreditNote, issueCreditNote, type CreditNote } from "../../shared/api/invoicing-operations.ts";
import { statementKeys, studentChargeKeys } from "../../shared/query-keys/charge-read-keys.ts";
import { creditNoteKeys, invoiceKeys } from "../../shared/query-keys/invoice-keys.ts";
import { paymentsReadKeys } from "../../shared/query-keys/payment-credit-keys.ts";
import { CREDIT_NOTE_STALE_CODES } from "./credit-note-failure.ts";

/** One credit note with its lines, the invoice it corrects, its reason, issuer, totals, CAI and content hash. A note is never edited, so nothing writes here. */
export function useCreditNoteDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: creditNoteKeys.detail(id),
    queryFn: () => send((token) => getCreditNote(token, id)),
  });
}

export interface IssueCreditNoteVariables {
  readonly invoiceId: string;
  readonly body: IssueCreditNoteRequest;
  readonly idempotencyKey: string;
}

/**
 * The issuance of a credit note. It moves money (the ledger reverses what is credited and the student is left with a credit) and takes a correlative that is
 * never given back, so nothing is optimistic and the `Idempotency-Key` of the person's intent travels with every try of it. When the server confirms, everything
 * derived is read again before the mutation resolves: the invoices (the detail, with its notes and what is left of each line, and the lists), the credit notes, the
 * payments (the credit of the student, its balance and its applications live under them), the statements (the balance and the credit line) and the charges of
 * the student. The indicators of the dashboard have no query yet; when they do, their prefix is invalidated here too. When the server says the invoice is no
 * longer as the screen assumed, the invoice is read again.
 */
export function useIssueCreditNote() {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CreditNote, Error, IssueCreditNoteVariables>({
    mutationFn: ({ invoiceId, body, idempotencyKey }) => send((token) => issueCreditNote(token, invoiceId, body, idempotencyKey)),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: invoiceKeys.all }),
        queryClient.invalidateQueries({ queryKey: creditNoteKeys.all }),
        queryClient.invalidateQueries({ queryKey: paymentsReadKeys.all }),
        queryClient.invalidateQueries({ queryKey: statementKeys.all }),
        queryClient.invalidateQueries({ queryKey: studentChargeKeys.all }),
      ]);
    },
    onError: async (error) => {
      if (error instanceof ApiFailure && error.result.kind === "problem" && CREDIT_NOTE_STALE_CODES.has(error.result.problem.code)) {
        await queryClient.invalidateQueries({ queryKey: invoiceKeys.all });
      }
    },
  });
}
