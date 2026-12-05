import { MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { TextAreaField, TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { ADJUSTMENT_CONTROL_IDS, ADJUSTMENT_REASON_MAX, ADJUSTMENT_REASON_MIN, type AdjustmentField, type AdjustmentValues } from "../adjustment-model.ts";
import type { StudentCharge } from "../charges-types.ts";

export interface AdjustmentRequestFormProps {
  readonly values: AdjustmentValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<AdjustmentField, string>>>;
  readonly form: ResourceFormView;
  /** How the charge is named (its concept and its month): the form is opened from a charge, so it never asks which one. */
  readonly chargeLabel: string;
  /** What is outstanding on the charge as the list showed it, already rounded by the server. The amount cannot be above it. */
  readonly outstanding: StudentCharge["outstanding"];
  readonly onChange: (field: AdjustmentField, value: string) => void;
  readonly onBlur: (field: AdjustmentField) => void;
  readonly onClose: () => void;
}

/**
 * The request of an adjustment on one charge: the amount to take off (above zero, up to what is outstanding, in the currency of the charge) and the reason.
 * The charge and what is outstanding on it are shown, never asked. The request is born pending and another person decides it; the adjustment does not
 * return the tax, which the form says.
 */
export function AdjustmentRequestForm({ values, fieldErrors, form, chargeLabel, outstanding, onChange, onBlur, onClose }: AdjustmentRequestFormProps) {
  const { t } = useAdminText();
  const bind = (field: AdjustmentField) => ({
    controlId: ADJUSTMENT_CONTROL_IDS[field],
    value: values[field],
    error: fieldErrors[field],
    onChange: (value: string) => {
      onChange(field, value);
    },
    onBlur: () => {
      onBlur(field);
    },
  });
  // How many characters the server counts: code points, so an emoji counts once.
  const count = Array.from(values.reason.trim()).length;

  return (
    <ResourceFormDialog
      title={t("charges.adjustment.request.title")}
      description={t("charges.adjustment.request.description")}
      submitLabel={t("charges.adjustment.request.submit")}
      form={form}
      onClose={onClose}
    >
      <p className="text-sm font-medium text-text-primary">{t("charges.adjustment.request.forCharge", { charge: chargeLabel })}</p>
      <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("charges.adjustment.request.outstanding")}</dt>
        <dd className="text-right">
          <MoneyAmount value={outstanding} emphasis="strong" />
        </dd>
      </dl>
      <TextField label={t("charges.adjustment.request.fields.amount")} required kind="numeric" description={t("charges.adjustment.request.help.amount")} {...bind("amount")} />
      <TextAreaField
        label={t("charges.adjustment.request.fields.reason")}
        required
        rows={4}
        maxLength={ADJUSTMENT_REASON_MAX}
        description={t("charges.adjustment.request.help.reason", { min: ADJUSTMENT_REASON_MIN, max: ADJUSTMENT_REASON_MAX })}
        {...bind("reason")}
      />
      <p className="text-right text-xs text-text-secondary tabular-nums">{t("charges.adjustment.request.counter", { count, max: ADJUSTMENT_REASON_MAX })}</p>
      <p className="text-sm text-text-secondary">{t("charges.adjustment.request.taxNote")}</p>
    </ResourceFormDialog>
  );
}
