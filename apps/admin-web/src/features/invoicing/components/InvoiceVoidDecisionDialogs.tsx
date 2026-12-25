import { DestructiveConfirmDialog } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { ResourceFormDialog } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { INVOICE_VOID_CONFIRMATION_WORD } from "../invoice-void-model.ts";
import type { InvoiceVoidRequest } from "../invoicing-types.ts";

/** What the person is deciding, restated from the request as the server holds it, so the decision is never blind: which invoice, and why it was asked. */
function Restatement({ request }: { readonly request: InvoiceVoidRequest }) {
  const { t } = useAdminText();
  return (
    <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("invoicing.voids.restatement.invoice")}</dt>
      <dd className="font-identifier">{request.invoiceNumber}</dd>
      <dt className="text-text-secondary">{t("invoicing.voids.restatement.reason")}</dt>
      <dd>{t(`invoicing.voids.reasons.${request.reason}`)}</dd>
      <dt className="text-text-secondary">{t("invoicing.voids.restatement.reasonText")}</dt>
      <dd className="whitespace-pre-wrap">{request.reasonText}</dd>
    </dl>
  );
}

export interface ApproveInvoiceVoidDialogProps {
  readonly request: InvoiceVoidRequest;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/**
 * The approval of a void changes a fiscal document for good (the number is consumed and never reused), so it is the F4 friction of the design system
 * (docs/ui-ux/04, section 8): the consequence and the reason of the request are in view, and the person types `ANULAR` before the button enables. The
 * issuer and the requester are the server refusals, told in the dialog.
 */
export function ApproveInvoiceVoidDialog({ request, form, onClose }: ApproveInvoiceVoidDialogProps) {
  const { t } = useAdminText();
  return (
    <DestructiveConfirmDialog
      open
      title={t("invoicing.voids.approve.title")}
      description={t("invoicing.voids.approve.description")}
      consequence={t("invoicing.voids.approve.consequence")}
      confirmationWord={INVOICE_VOID_CONFIRMATION_WORD}
      confirmLabel={t("invoicing.voids.approve.submit")}
      cancelLabel={t("resource.cancel")}
      submitting={form.submitting}
      statusMessage={form.liveMessage}
      {...(form.alert === undefined
        ? {}
        : {
            error: form.alert.message,
            ...(form.alert.traceId === undefined ? {} : { errorDetail: t("resource.trace", { traceId: form.alert.traceId }) }),
          })}
      errorRef={form.alertRef}
      onConfirm={form.onSubmit}
      onCancel={onClose}
    >
      <Restatement request={request} />
    </DestructiveConfirmDialog>
  );
}

export interface RejectInvoiceVoidDialogProps {
  readonly request: InvoiceVoidRequest;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/** The explicit rejection of a void request: it restates the request and says that the invoice stays issued. The rejection takes no reason. */
export function RejectInvoiceVoidDialog({ request, form, onClose }: RejectInvoiceVoidDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("invoicing.voids.reject.title")}
      description={t("invoicing.voids.reject.description")}
      submitLabel={t("invoicing.voids.reject.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
    </ResourceFormDialog>
  );
}
