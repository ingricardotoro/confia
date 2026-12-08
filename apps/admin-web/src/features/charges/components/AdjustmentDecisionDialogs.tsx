import { MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import { ADJUSTMENT_REASON_MAX, ADJUSTMENT_REASON_MIN } from "../adjustment-model.ts";
import type { Adjustment } from "../charges-types.ts";

/** The id of the reason of a rejection, so the container can move the focus to it when the person confirms with a reason that does not hold. */
export const ADJUSTMENT_REJECT_REASON_ID = "adjustment-reject-reason";

/** What the person is deciding, restated from the request as the server holds it, so the decision is never blind. */
function Restatement({ request }: { readonly request: Adjustment }) {
  const { t } = useAdminText();
  const none = t("charges.adjustment.detail.noValue");
  return (
    <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("charges.adjustment.restatement.student")}</dt>
      <dd>{request.studentCode ?? none}</dd>
      <dt className="text-text-secondary">{t("charges.adjustment.restatement.concept")}</dt>
      <dd>{request.conceptName ?? request.conceptCode ?? none}</dd>
      <dt className="text-text-secondary">{t("charges.adjustment.restatement.period")}</dt>
      <dd>{request.periodLabel ?? none}</dd>
      <dt className="text-text-secondary">{t("charges.adjustment.restatement.amount")}</dt>
      <dd className="text-right">
        <MoneyAmount value={request.amount} emphasis="strong" />
      </dd>
    </dl>
  );
}

export interface ApproveAdjustmentDialogProps {
  readonly request: Adjustment;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/** The explicit approval of an adjustment: it restates the request and says what approving does (what is owed on the charge drops and the ledger records it). */
export function ApproveAdjustmentDialog({ request, form, onClose }: ApproveAdjustmentDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.adjustment.approve.title")}
      description={t("charges.adjustment.approve.description")}
      submitLabel={t("charges.adjustment.approve.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
    </ResourceFormDialog>
  );
}

export interface RejectAdjustmentDialogProps {
  readonly request: Adjustment;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/** The explicit rejection of an adjustment: it restates the request and asks for the reason (20 to 500 characters). */
export function RejectAdjustmentDialog({ request, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: RejectAdjustmentDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.adjustment.reject.title")}
      description={t("charges.adjustment.reject.description")}
      submitLabel={t("charges.adjustment.reject.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
      <TextAreaField
        label={t("charges.adjustment.reject.reason")}
        controlId={ADJUSTMENT_REJECT_REASON_ID}
        required
        maxLength={ADJUSTMENT_REASON_MAX}
        description={t("charges.adjustment.reject.reasonHelp", { min: ADJUSTMENT_REASON_MIN, max: ADJUSTMENT_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}
