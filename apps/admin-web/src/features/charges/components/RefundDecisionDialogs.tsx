import { Alert, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { CreditRefund } from "../charges-types.ts";
import { REFUND_DECISION_REASON_ID, REFUND_REASON_MAX, REFUND_REASON_MIN } from "../credit-refund-model.ts";

/** What the person is deciding, restated from the request as the server holds it, so the decision is never blind: for whom, how, how much and why. */
export function RefundRestatement({ refund }: { readonly refund: CreditRefund }) {
  const { t } = useAdminText();
  return (
    <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("charges.refund.restatement.student")}</dt>
      <dd>{refund.studentCode ?? t("charges.refund.list.noValue")}</dd>
      <dt className="text-text-secondary">{t("charges.refund.restatement.method")}</dt>
      <dd>{t(`charges.refund.methods.${refund.method}`)}</dd>
      <dt className="text-text-secondary">{t("charges.refund.restatement.amount")}</dt>
      <dd className="text-right">
        <MoneyAmount value={refund.amount} emphasis="strong" />
      </dd>
      <dt className="text-text-secondary">{t("charges.refund.restatement.reason")}</dt>
      <dd className="whitespace-pre-wrap">{refund.reason}</dd>
    </dl>
  );
}

export interface ApproveRefundDialogProps {
  readonly refund: CreditRefund;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/**
 * The approval of a refund reserves the amount of the credit of the student. No entry is written and no cash moves yet, but nothing else can use that credit
 * from now on, so the consequence and the reason of the request are in view and the confirmation is explicit. The requester is the server refusal, told in the dialog.
 */
export function ApproveRefundDialog({ refund, form, onClose }: ApproveRefundDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.refund.approve.title")}
      description={t("charges.refund.approve.description")}
      submitLabel={t("charges.refund.approve.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <RefundRestatement refund={refund} />
      <Alert variant="warning">
        <p>{t("charges.refund.approve.consequence")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}

export interface RefundReasonDialogProps {
  readonly refund: CreditRefund;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/** The explicit rejection of a refund: it restates the request and asks for the reason (20 to 500 characters). Nothing is reserved. */
export function RejectRefundDialog({ refund, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: RefundReasonDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.refund.reject.title")}
      description={t("charges.refund.reject.description")}
      submitLabel={t("charges.refund.reject.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <RefundRestatement refund={refund} />
      <TextAreaField
        label={t("charges.refund.reject.reason")}
        controlId={REFUND_DECISION_REASON_ID}
        required
        maxLength={REFUND_REASON_MAX}
        description={t("charges.refund.reject.reasonHelp", { min: REFUND_REASON_MIN, max: REFUND_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}

/** The explicit cancellation of an approved refund nobody delivered: it restates the request and asks for the reason (20 to 500 characters). The reservation is released. */
export function CancelRefundDialog({ refund, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: RefundReasonDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.refund.cancel.title")}
      description={t("charges.refund.cancel.description")}
      submitLabel={t("charges.refund.cancel.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <RefundRestatement refund={refund} />
      <TextAreaField
        label={t("charges.refund.cancel.reason")}
        controlId={REFUND_DECISION_REASON_ID}
        required
        maxLength={REFUND_REASON_MAX}
        description={t("charges.refund.cancel.reasonHelp", { min: REFUND_REASON_MIN, max: REFUND_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}
