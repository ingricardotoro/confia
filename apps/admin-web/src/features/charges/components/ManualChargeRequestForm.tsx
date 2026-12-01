import { Alert, Button } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { FieldGrid, OptionField, TextAreaField, TextField, type Option } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import {
  MANUAL_CHARGE_CONTROL_IDS,
  MANUAL_CHARGE_CURRENCIES,
  MANUAL_CHARGE_REASON_MAX,
  MANUAL_CHARGE_REASON_MIN,
  type ManualChargeField,
  type ManualChargeValues,
} from "../manual-charge-model.ts";

export interface ManualChargeRequestFormProps {
  readonly values: ManualChargeValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<ManualChargeField, string>>>;
  readonly form: ResourceFormView;
  /** How the student of the request is named: the form is opened from their charges, so it never asks which student. */
  readonly studentLabel: string;
  /** The active concepts of the catalog: an inactive one is never offered. */
  readonly conceptOptions: readonly Option[];
  /** Set when the concepts failed to load. */
  readonly lookupFailure?: { readonly onRetry: () => void } | undefined;
  /** The concepts loaded and none is active. */
  readonly noConcepts: boolean;
  readonly onChange: (field: ManualChargeField, value: string) => void;
  readonly onBlur: (field: ManualChargeField) => void;
  readonly onClose: () => void;
}

/**
 * The request of a manual charge: the concept, the currency and the base amount, the month, the due date and the reason. The tax and the total are not
 * asked: the system computes them when the request is sent and shows them afterwards. The request is born pending and another person decides it.
 */
export function ManualChargeRequestForm({
  values,
  fieldErrors,
  form,
  studentLabel,
  conceptOptions,
  lookupFailure,
  noConcepts,
  onChange,
  onBlur,
  onClose,
}: ManualChargeRequestFormProps) {
  const { t } = useAdminText();
  const bind = (field: ManualChargeField) => ({
    controlId: MANUAL_CHARGE_CONTROL_IDS[field],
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
      title={t("charges.manualCharge.request.title")}
      description={t("charges.manualCharge.request.description")}
      submitLabel={t("charges.manualCharge.request.submit")}
      form={form}
      onClose={onClose}
    >
      <p className="text-sm font-medium text-text-primary">{t("charges.manualCharge.request.forStudent", { student: studentLabel })}</p>
      {lookupFailure === undefined ? null : (
        <Alert variant="warning">
          <p>{t("resource.optionsFailed")}</p>
          <Button variant="secondary" size="xs" className="mt-2" onClick={lookupFailure.onRetry}>
            {t("resource.retryOptions")}
          </Button>
        </Alert>
      )}
      {noConcepts ? (
        <Alert variant="info">
          <p>{t("charges.manualCharge.request.noActiveConcepts")}</p>
        </Alert>
      ) : null}
      <OptionField
        label={t("charges.manualCharge.request.fields.concept")}
        required
        options={conceptOptions}
        placeholder={t("resource.chooseOption")}
        {...bind("paymentConceptId")}
      />
      <FieldGrid>
        <OptionField
          label={t("charges.manualCharge.request.fields.currency")}
          required
          options={MANUAL_CHARGE_CURRENCIES.map((currency) => ({ value: currency, label: t(`charges.manualCharge.request.currencies.${currency}`) }))}
          {...bind("currency")}
        />
        <TextField label={t("charges.manualCharge.request.fields.amount")} required kind="numeric" description={t("charges.manualCharge.request.help.amount")} {...bind("amount")} />
      </FieldGrid>
      <FieldGrid>
        <TextField label={t("charges.manualCharge.request.fields.period")} required kind="date" description={t("charges.manualCharge.request.help.period")} {...bind("periodStart")} />
        <TextField label={t("charges.manualCharge.request.fields.dueOn")} required kind="date" description={t("charges.manualCharge.request.help.dueOn")} {...bind("dueOn")} />
      </FieldGrid>
      <TextAreaField
        label={t("charges.manualCharge.request.fields.reason")}
        required
        rows={4}
        maxLength={MANUAL_CHARGE_REASON_MAX}
        description={t("charges.manualCharge.request.help.reason", { min: MANUAL_CHARGE_REASON_MIN, max: MANUAL_CHARGE_REASON_MAX })}
        {...bind("reason")}
      />
      <p className="text-right text-xs text-text-secondary tabular-nums">{t("charges.manualCharge.request.counter", { count, max: MANUAL_CHARGE_REASON_MAX })}</p>
      <p className="text-sm text-text-secondary">{t("charges.manualCharge.request.taxNote")}</p>
    </ResourceFormDialog>
  );
}
