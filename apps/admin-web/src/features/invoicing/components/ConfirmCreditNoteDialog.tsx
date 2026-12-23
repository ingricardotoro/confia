import { Alert, Button, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { InvoiceLine } from "../invoicing-types.ts";

export interface ConfirmCreditNoteDialogProps {
  readonly invoiceNumber: string;
  /** The lines the person credits, with the amount as typed (already checked) in the currency of the line. */
  readonly credited: readonly { readonly line: InvoiceLine; readonly amount: string }[];
  /** Already worded. */
  readonly reason: string;
  readonly reasonText: string;
  readonly form: ResourceFormView;
  /** Back to the first step, with what was typed. */
  readonly onBack: () => void;
  readonly onClose: () => void;
}

/**
 * The explicit confirmation of the issuance of a credit note (docs/ui-ux/04, section 8: what, how much, whose and what is generated). It restates the invoice, each
 * line with the amount typed and the reason, and says that the document takes the next number, cannot be undone and leaves the credited amount as a credit of the student.
 * It shows no total: the server adds the note up (tax and rounding included) and answers with it.
 */
export function ConfirmCreditNoteDialog({ invoiceNumber, credited, reason, reasonText, form, onBack, onClose }: ConfirmCreditNoteDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("invoicing.creditNotes.confirm.title")}
      description={t("invoicing.creditNotes.confirm.description")}
      submitLabel={t("invoicing.creditNotes.confirm.submit")}
      submitVariant="destructive"
      size="lg"
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("invoicing.creditNotes.confirm.invoice")}</dt>
        <dd className="font-identifier">{invoiceNumber}</dd>
        <dt className="text-text-secondary">{t("invoicing.creditNotes.confirm.reason")}</dt>
        <dd>{reason}</dd>
        {reasonText === "" ? null : (
          <>
            <dt className="text-text-secondary">{t("invoicing.creditNotes.confirm.reasonText")}</dt>
            <dd className="break-words">{reasonText}</dd>
          </>
        )}
      </dl>
      <h3 className="text-sm font-semibold text-text-primary">{t("invoicing.creditNotes.confirm.linesHeading")}</h3>
      <ul className="flex flex-col gap-1 text-sm">
        {credited.map(({ line, amount }) => (
          <li key={line.lineNumber} className="flex items-baseline justify-between gap-4">
            <span>{t("invoicing.creditNotes.confirm.lineLabel", { number: line.lineNumber, description: line.description })}</span>
            <MoneyAmount value={{ amount, currency: line.lineTotal.currency }} size="sm" emphasis="strong" />
          </li>
        ))}
      </ul>
      <p className="text-sm text-text-secondary">{t("invoicing.creditNotes.confirm.consequence")}</p>
      <Alert variant="warning">
        <p>{t("invoicing.creditNotes.confirm.provisional")}</p>
      </Alert>
      <Button variant="secondary" size="sm" disabled={form.submitting} onClick={onBack} className="self-start">
        {t("invoicing.creditNotes.confirm.back")}
      </Button>
    </ResourceFormDialog>
  );
}
