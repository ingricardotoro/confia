import { Alert } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { OptionField, TextAreaField, type Option } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { INVOICE_VOID_CONTROL_IDS, INVOICE_VOID_TEXT_MAX, INVOICE_VOID_TEXT_MIN, type InvoiceVoidField } from "../invoice-void-model.ts";

export interface RequestInvoiceVoidDialogProps {
  readonly invoiceNumber: string;
  /** What the form holds, by field. */
  readonly values: Readonly<Record<InvoiceVoidField, string>>;
  /** Already translated. */
  readonly errors: Readonly<Partial<Record<InvoiceVoidField, string>>>;
  /** The reasons of the catalog, already worded. */
  readonly reasons: readonly Option[];
  readonly form: ResourceFormView;
  readonly onChange: (field: InvoiceVoidField, value: string) => void;
  readonly onBlur: (field: InvoiceVoidField) => void;
  readonly onClose: () => void;
}

/**
 * The request to void an issued invoice: a reason of the catalog and the person's words (20 to 500 characters). It says what the request is, that another
 * person decides it and that nothing changes while it waits, and that the rules are provisional. Submitting sends the request once: it is a record, not the void.
 */
export function RequestInvoiceVoidDialog({ invoiceNumber, values, errors, reasons, form, onChange, onBlur, onClose }: RequestInvoiceVoidDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("invoicing.voids.request.title")}
      description={t("invoicing.voids.request.description")}
      submitLabel={t("invoicing.voids.request.submit")}
      size="lg"
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("invoicing.voids.request.invoice")}</dt>
        <dd className="font-identifier">{invoiceNumber}</dd>
      </dl>
      <OptionField
        label={t("invoicing.voids.request.reason")}
        controlId={INVOICE_VOID_CONTROL_IDS.reason}
        required
        placeholder={t("invoicing.voids.request.reasonPlaceholder")}
        options={reasons}
        value={values.reason}
        error={errors.reason}
        onChange={(value) => {
          onChange("reason", value);
        }}
        onBlur={() => {
          onBlur("reason");
        }}
      />
      <TextAreaField
        label={t("invoicing.voids.request.reasonText")}
        controlId={INVOICE_VOID_CONTROL_IDS.reasonText}
        required
        maxLength={INVOICE_VOID_TEXT_MAX}
        description={t("invoicing.voids.request.reasonTextHelp", { min: INVOICE_VOID_TEXT_MIN, max: INVOICE_VOID_TEXT_MAX })}
        value={values.reasonText}
        error={errors.reasonText}
        onChange={(value) => {
          onChange("reasonText", value);
        }}
        onBlur={() => {
          onBlur("reasonText");
        }}
      />
      <Alert variant="info">
        <p>{t("invoicing.voids.request.consequence")}</p>
      </Alert>
      <Alert variant="warning">
        <p>{t("invoicing.voids.provisional")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}
