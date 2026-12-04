import { MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import type { ManualCharge } from "../charges-types.ts";
import { MANUAL_CHARGE_REASON_MAX, MANUAL_CHARGE_REASON_MIN } from "../manual-charge-model.ts";

/** The id of the reason of a rejection, so the container can move the focus to it when the person confirms with a reason that does not hold. */
export const MANUAL_CHARGE_REJECT_REASON_ID = "manual-charge-reject-reason";

/** What the person is deciding, restated from the request as the server holds it, so the decision is never blind. */
function Restatement({ request }: { readonly request: ManualCharge }) {
  const { t } = useAdminText();
  return (
    <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("charges.manualCharge.restatement.student")}</dt>
      <dd>{request.studentCode ?? t("charges.manualCharge.detail.noValue")}</dd>
      <dt className="text-text-secondary">{t("charges.manualCharge.restatement.concept")}</dt>
      <dd>{request.conceptName ?? request.conceptCode ?? t("charges.manualCharge.detail.noValue")}</dd>
      <dt className="text-text-secondary">{t("charges.manualCharge.restatement.period")}</dt>
      <dd>{request.periodLabel}</dd>
      <dt className="text-text-secondary">{t("charges.manualCharge.restatement.total")}</dt>
      <dd className="text-right">
        <MoneyAmount value={request.total} emphasis="strong" />
      </dd>
    </dl>
  );
}

export interface ApproveManualChargeDialogProps {
  readonly request: ManualCharge;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/** The explicit approval of a manual charge: it restates the request and says what approving does (the charge is created and booked in the ledger). */
export function ApproveManualChargeDialog({ request, form, onClose }: ApproveManualChargeDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.manualCharge.approve.title")}
      description={t("charges.manualCharge.approve.description")}
      submitLabel={t("charges.manualCharge.approve.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
    </ResourceFormDialog>
  );
}

export interface RejectManualChargeDialogProps {
  readonly request: ManualCharge;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/** The explicit rejection of a manual charge: it restates the request and asks for the reason (20 to 500 characters). */
export function RejectManualChargeDialog({ request, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: RejectManualChargeDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.manualCharge.reject.title")}
      description={t("charges.manualCharge.reject.description")}
      submitLabel={t("charges.manualCharge.reject.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
      <TextAreaField
        label={t("charges.manualCharge.reject.reason")}
        controlId={MANUAL_CHARGE_REJECT_REASON_ID}
        required
        maxLength={MANUAL_CHARGE_REASON_MAX}
        description={t("charges.manualCharge.reject.reasonHelp", { min: MANUAL_CHARGE_REASON_MIN, max: MANUAL_CHARGE_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}
