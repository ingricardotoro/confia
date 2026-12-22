import { useQuery } from "@tanstack/react-query";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import { getInvoice } from "../../shared/api/invoicing-operations.ts";
import { invoiceKeys } from "../../shared/query-keys/invoice-keys.ts";

/** One invoice with its lines, issuer, receiver (without the RTN), totals, CAI and content hash. An invoice is never edited, so nothing writes here. */
export function useInvoiceDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: invoiceKeys.detail(id),
    queryFn: () => send((token) => getInvoice(token, id)),
  });
}
