import { Alert, Button, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { OptionField, TextAreaField, TextField, type Option } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { controlIdOf, lineFieldOf, REASON_TEXT_MAX } from "../credit-note-model.ts";
import type { InvoiceLine } from "../invoicing-types.ts";

export interface IssueCreditNoteDialogProps {
  readonly invoiceNumber: string;
  readonly lines: readonly InvoiceLine[];
  /** What the form holds, by field (`lineFieldOf` for each line, `reason` and `reasonText`). */
  readonly values: Readonly<Record<string, string>>;
  /** Already translated. */
  readonly errors: Readonly<Partial<Record<string, string>>>;
  /** The reasons of the catalog, already worded. */
  readonly reasons: readonly Option[];
  readonly form: ResourceFormView;
  readonly onChange: (field: string, value: string) => void;
  readonly onBlur: (field: string) => void;
  readonly onClose: () => void;
}

/**
 * The first step of a credit note: how much is credited of each line of the invoice and why. Next to each line the dialog shows what the server says is left
 * to credit of it (the most it accepts), and offers to take all of it, which copies that text into the field: the browser adds, rounds and prorates nothing.
 * Submitting does not issue anything: it asks for the confirmation, which is the next step.
 */
export function IssueCreditNoteDialog({ invoiceNumber, lines, values, errors, reasons, form, onChange, onBlur, onClose }: IssueCreditNoteDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("invoicing.creditNotes.form.title")}
      description={t("invoicing.creditNotes.form.description")}
      submitLabel={t("invoicing.creditNotes.form.submit")}
      size="lg"
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("invoicing.creditNotes.confirm.invoice")}</dt>
        <dd className="font-identifier">{invoiceNumber}</dd>
      </dl>
      <fieldset className="flex flex-col gap-3">
        <legend className="text-sm font-semibold text-text-primary">{t("invoicing.creditNotes.form.linesHeading")}</legend>
        <p className="text-sm text-text-secondary">{t("invoicing.creditNotes.form.linesHelp")}</p>
        {lines.map((line) => {
          const field = lineFieldOf(line.lineNumber);
          const uncredited = line.uncreditedTotal;
          return (
            <div key={line.lineNumber} className="grid grid-cols-1 items-start gap-2 sm:grid-cols-[1fr_auto]">
              <TextField
                label={t("invoicing.creditNotes.form.lineLabel", { number: line.lineNumber, description: line.description })}
                controlId={controlIdOf(field)}
                kind="numeric"
                value={values[field] ?? ""}
                error={errors[field]}
                onChange={(value) => {
                  onChange(field, value);
                }}
                onBlur={() => {
                  onBlur(field);
                }}
              />
              {uncredited === undefined ? null : (
                <div className="flex flex-col items-start gap-1 sm:items-end sm:pt-6">
                  <span className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{t("invoicing.creditNotes.form.uncredited")}</span>
                  <MoneyAmount value={uncredited} size="sm" emphasis="strong" />
                  <Button
                    variant="secondary"
                    size="sm"
                    aria-label={t("invoicing.creditNotes.form.creditRest", { number: line.lineNumber })}
                    onClick={() => {
                      onChange(field, uncredited.amount);
                    }}
                  >
                    {t("invoicing.creditNotes.form.creditRestShort")}
                  </Button>
                </div>
              )}
            </div>
          );
        })}
      </fieldset>
      <OptionField
        label={t("invoicing.creditNotes.form.reason")}
        controlId={controlIdOf("reason")}
        required
        placeholder={t("invoicing.creditNotes.form.reasonPlaceholder")}
        options={reasons}
        value={values.reason ?? ""}
        error={errors.reason}
        onChange={(value) => {
          onChange("reason", value);
        }}
        onBlur={() => {
          onBlur("reason");
        }}
      />
      <TextAreaField
        label={t("invoicing.creditNotes.form.reasonText")}
        controlId={controlIdOf("reasonText")}
        required={values.reason === "other"}
        description={t("invoicing.creditNotes.form.reasonTextHelp")}
        maxLength={REASON_TEXT_MAX}
        value={values.reasonText ?? ""}
        error={errors.reasonText}
        onChange={(value) => {
          onChange("reasonText", value);
        }}
        onBlur={() => {
          onBlur("reasonText");
        }}
      />
      <Alert variant="warning">
        <p>{t("invoicing.creditNotes.confirm.provisional")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}
