import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { InvoiceVoidRequest } from "../invoicing-types.ts";

export interface InvoiceVoidRequestSummaryProps {
  readonly request: InvoiceVoidRequest;
  /** Whether the person looking is the account that asked, so the request says «Usted» and not the account. */
  readonly isRequester: boolean;
  /** The accessible name of the list of data. */
  readonly label: string;
  /** Whether the number of the invoice is part of the data (the detail of the request says it; the panel of the invoice already is the invoice). */
  readonly withInvoice?: boolean;
}

/**
 * The data of a request to void an invoice as the server holds it, and its decision when it has one: the reason, the person's words, who asked and when,
 * until when it can be decided, and who decided and when. Every instant is the server's own, shown in the time of Honduras. The words of the person are
 * text, never markup.
 */
export function InvoiceVoidRequestSummary({ request, isRequester, label, withInvoice = false }: InvoiceVoidRequestSummaryProps) {
  const { t } = useAdminText();
  return (
    <>
      <dl aria-label={label} className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
        {withInvoice ? (
          <>
            <dt className="text-text-secondary">{t("invoicing.voids.fields.invoice")}</dt>
            <dd className="font-identifier">{request.invoiceNumber}</dd>
          </>
        ) : null}
        <dt className="text-text-secondary">{t("invoicing.voids.fields.reason")}</dt>
        <dd>{t(`invoicing.voids.reasons.${request.reason}`)}</dd>
        <dt className="text-text-secondary">{t("invoicing.voids.fields.reasonText")}</dt>
        <dd className="whitespace-pre-wrap">{request.reasonText}</dd>
        <dt className="text-text-secondary">{t("invoicing.voids.fields.requestedBy")}</dt>
        <dd className="break-all">{isRequester ? t("invoicing.voids.detail.requesterYou") : request.requestedBy}</dd>
        <dt className="text-text-secondary">{t("invoicing.voids.fields.requestedAt")}</dt>
        <dd>{formatInstant(request.requestedAt)}</dd>
        <dt className="text-text-secondary">{t("invoicing.voids.fields.expiresAt")}</dt>
        <dd>{formatInstant(request.expiresAt)}</dd>
        {request.decision === undefined ? null : (
          <>
            <dt className="text-text-secondary">{t("invoicing.voids.fields.decision")}</dt>
            <dd>{t(`invoicing.voids.decisionKinds.${request.decision.outcome}`)}</dd>
            <dt className="text-text-secondary">{t("invoicing.voids.fields.decidedBy")}</dt>
            <dd className="break-all">{request.decision.decidedBy}</dd>
            <dt className="text-text-secondary">{t("invoicing.voids.fields.decidedAt")}</dt>
            <dd>{formatInstant(request.decision.decidedAt)}</dd>
          </>
        )}
      </dl>
    </>
  );
}
