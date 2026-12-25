import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { ApproveInvoiceVoidDialog, RejectInvoiceVoidDialog } from "./components/InvoiceVoidDecisionDialogs.tsx";
import { invoiceVoidFailureOf } from "./invoice-void-failure.ts";
import type { InvoiceVoidRequest } from "./invoicing-types.ts";
import { useApproveInvoiceVoid, useRejectInvoiceVoid } from "./use-invoice-void-queries.ts";

export interface InvoiceVoidDecisionContainerProps {
  /** The request as the screen read it. */
  readonly request: InvoiceVoidRequest;
  readonly onClose: () => void;
  /** The server confirmed and the invoices and the requests (and, after an approval, the payments) are already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the approval of a void: the request is sent once, with no body, and every refusal of the server is told in the dialog (the person who issued
 * the invoice or who asked cannot decide it, a request already decided or expired, an invoice that was credited or voided meanwhile, a person without the
 * permission). It changes a fiscal document for good, so nothing is optimistic and the `Idempotency-Key` belongs to the approval the person made: it travels
 * again unchanged if the answer never arrived. The typed word is the dialog's and never leaves it.
 */
export function ApproveInvoiceVoidContainer({ request, onClose, onDecided }: InvoiceVoidDecisionContainerProps) {
  const approving = useApproveInvoiceVoid();
  const decide = useDecisionIntent(invoiceVoidFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => decide(JSON.stringify(["approve", request.id]), (idempotencyKey) => approving.mutateAsync({ id: request.id, idempotencyKey }), onDecided),
    waitingKey: "invoicing.voids.approve.sending",
  });

  return <ApproveInvoiceVoidDialog request={request} form={form} onClose={onClose} />;
}

/** The behavior of the rejection: the request is sent once with no body, and every refusal is told in the dialog. */
export function RejectInvoiceVoidContainer({ request, onClose, onDecided }: InvoiceVoidDecisionContainerProps) {
  const rejecting = useRejectInvoiceVoid();
  const decide = useDecisionIntent(invoiceVoidFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => decide(JSON.stringify(["reject", request.id]), (idempotencyKey) => rejecting.mutateAsync({ id: request.id, idempotencyKey }), onDecided),
    waitingKey: "invoicing.voids.reject.sending",
  });

  return <RejectInvoiceVoidDialog request={request} form={form} onClose={onClose} />;
}
