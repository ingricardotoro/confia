import { useAdminText } from "../../i18n/use-admin-text.ts";
import type { InvoiceVoidRequest } from "../../shared/api/invoice-void-operations.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { RequestInvoiceVoidDialog } from "./components/RequestInvoiceVoidDialog.tsx";
import { INVOICE_VOID_CONTROL_IDS, INVOICE_VOID_REASONS, invoiceVoidBodyOf, validateInvoiceVoidRequest, type InvoiceVoidField } from "./invoice-void-model.ts";
import { invoiceVoidFailureOf } from "./invoice-void-failure.ts";
import type { Invoice } from "./invoicing-types.ts";
import { useRequestInvoiceVoid } from "./use-invoice-void-queries.ts";

export interface RequestInvoiceVoidContainerProps {
  readonly invoice: Pick<Invoice, "id" | "number">;
  readonly onClose: () => void;
  /** The server recorded the request; the invoice and the requests are already read again. */
  readonly onRequested: (request: InvoiceVoidRequest) => void;
}

/**
 * The behavior of the request to void an invoice: the reason and the words are checked here (and again by the server), the request is sent once and the
 * `Idempotency-Key` belongs to the request the person made. The key is made once and travels again unchanged while the outcome is unknown (the network
 * failed, the answer made no sense, the server failed), so a retry never records a second request; it is renewed after a definite refusal and whenever what
 * is sent changed. Nothing is optimistic: what is shown afterwards is what the server sent.
 */
export function RequestInvoiceVoidContainer({ invoice, onClose, onRequested }: RequestInvoiceVoidContainerProps) {
  const { t } = useAdminText();
  const requesting = useRequestInvoiceVoid();
  const decide = useDecisionIntent(invoiceVoidFailureOf);

  const form = useAccessForm<InvoiceVoidField>({
    fields: {
      reason: { controlId: INVOICE_VOID_CONTROL_IDS.reason, initialValue: "" },
      reasonText: { controlId: INVOICE_VOID_CONTROL_IDS.reasonText, initialValue: "", normalize: (raw: string) => raw.trim() },
    },
    validate: validateInvoiceVoidRequest,
    submit: (values) => {
      const body = invoiceVoidBodyOf(values);
      let requested: InvoiceVoidRequest | undefined;
      return decide(
        JSON.stringify(["invoice-void-request", invoice.id, body]),
        async (idempotencyKey) => {
          requested = await requesting.mutateAsync({ invoiceId: invoice.id, body, idempotencyKey });
        },
        () => {
          if (requested !== undefined) onRequested(requested);
        },
      );
    },
    waitingKey: "invoicing.voids.request.sending",
  });

  const reasons = INVOICE_VOID_REASONS.map((reason) => ({ value: reason, label: t(`invoicing.voids.reasons.${reason}`) }));

  return (
    <RequestInvoiceVoidDialog
      invoiceNumber={invoice.number}
      values={form.values}
      errors={form.fieldErrors}
      reasons={reasons}
      form={form}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
