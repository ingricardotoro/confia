import { Alert, Button, MoneyAmount, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { OptionField, TextAreaField, TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { CurrencyCredit } from "../charges-types.ts";
import { REFUND_CONTROL_IDS, REFUND_METHODS, REFUND_REASON_MAX, REFUND_REASON_MIN, refundTextLength, type RefundField, type RefundValues } from "../credit-refund-model.ts";

/** A current guardian of the student, as the server listed them: the people the money can be given back to. */
export interface RefundGuardian {
  readonly id: string;
  readonly name: string;
  readonly code: string;
}

/** The guardians of the student: read when the dialog opens, so the three states are the dialog's. */
export type RefundGuardiansState =
  | { readonly kind: "loading" }
  /** Already translated; the read can be retried. */
  | { readonly kind: "error"; readonly message: string; readonly onRetry: () => void }
  | { readonly kind: "ready"; readonly guardians: readonly RefundGuardian[] };

export interface RefundRequestDialogProps {
  /** The credit of the currency to give back, as the server computed it for this moment. */
  readonly credit: CurrencyCredit;
  readonly guardians: RefundGuardiansState;
  readonly values: RefundValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<RefundField, string>>>;
  readonly form: ResourceFormView;
  readonly onChange: (field: RefundField, value: string) => void;
  readonly onBlur: (field: RefundField) => void;
  readonly onClose: () => void;
}

/**
 * The request to give back part or all of the credit of a student to one of their guardians: the guardian, the method (cash or transfer), the amount (above
 * zero, typed as text) and the reason. The credit is the server's figure, shown through the money component; whether the amount reaches, and whether the guardian
 * is a current one, is the server's to decide, so the browser compares and adds nothing. The request is born pending and another person decides it.
 */
export function RefundRequestDialog({ credit, guardians, values, fieldErrors, form, onChange, onBlur, onClose }: RefundRequestDialogProps) {
  const { t } = useAdminText();
  const bind = (field: RefundField) => ({
    controlId: REFUND_CONTROL_IDS[field],
    value: values[field],
    error: fieldErrors[field],
    onChange: (value: string) => {
      onChange(field, value);
    },
    onBlur: () => {
      onBlur(field);
    },
  });
  const count = refundTextLength(values.reason);

  return (
    <ResourceFormDialog
      title={t("charges.refund.request.title")}
      description={t("charges.refund.request.description")}
      submitLabel={t("charges.refund.request.submit")}
      size="lg"
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("charges.refund.request.available")}</dt>
        <dd className="text-right">
          <MoneyAmount value={credit.available} size="sm" emphasis="strong" />
        </dd>
      </dl>
      {guardians.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-2">
          <p role="status" className="sr-only">
            {t("charges.refund.request.guardiansLoading")}
          </p>
          <Skeleton className="h-10 w-full" />
        </div>
      ) : guardians.kind === "error" ? (
        <Alert variant="destructive" id={REFUND_CONTROL_IDS.guardian}>
          <div className="flex flex-col items-start gap-2">
            <p>{guardians.message}</p>
            <Button type="button" size="sm" variant="secondary" onClick={guardians.onRetry}>
              {t("charges.refund.request.guardiansRetry")}
            </Button>
          </div>
        </Alert>
      ) : guardians.guardians.length === 0 ? (
        <Alert variant="warning" id={REFUND_CONTROL_IDS.guardian}>
          <p>{t("charges.refund.request.guardiansEmpty")}</p>
        </Alert>
      ) : (
        <OptionField
          label={t("charges.refund.request.fields.guardian")}
          required
          placeholder={t("charges.refund.request.guardianPlaceholder")}
          options={guardians.guardians.map((guardian) => ({ value: guardian.id, label: t("charges.refund.request.guardianOption", { name: guardian.name, code: guardian.code }) }))}
          {...bind("guardian")}
        />
      )}
      <OptionField
        label={t("charges.refund.request.fields.method")}
        required
        placeholder={t("charges.refund.request.methodPlaceholder")}
        options={REFUND_METHODS.map((method) => ({ value: method, label: t(`charges.refund.methods.${method}`) }))}
        {...bind("method")}
      />
      <TextField label={t("charges.refund.request.fields.amount")} required kind="numeric" description={t("charges.refund.request.help.amount")} {...bind("amount")} />
      <TextAreaField
        label={t("charges.refund.request.fields.reason")}
        required
        rows={4}
        maxLength={REFUND_REASON_MAX}
        description={t("charges.refund.request.help.reason", { min: REFUND_REASON_MIN, max: REFUND_REASON_MAX })}
        {...bind("reason")}
      />
      <p className="text-right text-xs text-text-secondary tabular-nums">{t("charges.refund.request.counter", { count, max: REFUND_REASON_MAX })}</p>
      <Alert variant="warning">
        <p>{t("charges.refund.request.consequence")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}
