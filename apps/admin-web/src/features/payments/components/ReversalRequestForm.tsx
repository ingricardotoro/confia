import { Alert, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatIsoDate } from "../../../shared/format/format-date.ts";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import { REVERSAL_REASON_MAX, REVERSAL_REASON_MIN, reasonLength } from "../reversal-model.ts";
import type { Payment } from "../payments-types.ts";

export const REVERSAL_REQUEST_REASON_ID = "payment-reversal-reason";

export interface ReversalRequestFormProps {
  /** The confirmed payment the request is for. It is shown, never asked. */
  readonly payment: Payment;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/**
 * The request of the reversal of a payment: the reason (20 to 500 characters) and the written consequence, which says what an approval does (the charges
 * the payment covered are open again) and, for cash, that the expected cash of the session drops. The request is born pending and another person decides it.
 */
export function ReversalRequestForm({ payment, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: ReversalRequestFormProps) {
  const { t } = useAdminText();
  const count = reasonLength(reason);

  return (
    <ResourceFormDialog
      title={t("payments.reversal.request.title")}
      description={t("payments.reversal.request.description")}
      submitLabel={t("payments.reversal.request.submit")}
      form={form}
      onClose={onClose}
    >
      <p className="text-sm font-medium text-text-primary">
        {t("payments.reversal.request.forPayment", { student: payment.studentCode ?? t("payments.detail.noValue"), date: formatIsoDate(payment.receivedOn) })}
      </p>
      <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("payments.reversal.request.amount")}</dt>
        <dd className="text-right">
          <MoneyAmount value={payment.amount} emphasis="strong" />
        </dd>
      </dl>
      <Alert variant="warning">
        <p>{t("payments.reversal.request.consequence")}</p>
        {payment.method === "CASH" ? <p className="mt-1">{t("payments.reversal.request.cashConsequence")}</p> : null}
      </Alert>
      <TextAreaField
        label={t("payments.reversal.request.reason")}
        controlId={REVERSAL_REQUEST_REASON_ID}
        required
        rows={4}
        maxLength={REVERSAL_REASON_MAX}
        description={t("payments.reversal.request.reasonHelp", { min: REVERSAL_REASON_MIN, max: REVERSAL_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
      <p className="text-right text-xs text-text-secondary tabular-nums">{t("payments.reversal.request.counter", { count, max: REVERSAL_REASON_MAX })}</p>
    </ResourceFormDialog>
  );
}
