import { DestructiveConfirmDialog, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { ResourceFormDialog } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import { REVERSAL_CONFIRMATION_WORD, REVERSAL_REASON_MAX, REVERSAL_REASON_MIN } from "../reversal-model.ts";
import type { PaymentReversal } from "../payments-types.ts";

/** The id of the reason of a rejection, so the container can move the focus to it when the person confirms with a reason that does not hold. */
export const REVERSAL_REJECT_REASON_ID = "payment-reversal-reject-reason";

/** What the person is deciding, restated from the request as the server holds it, so the decision is never blind: whose payment, how much, and why it was asked. */
function Restatement({ request }: { readonly request: PaymentReversal }) {
  const { t } = useAdminText();
  return (
    <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("payments.reversal.restatement.student")}</dt>
      <dd>{request.studentCode ?? t("payments.reversal.detail.noValue")}</dd>
      <dt className="text-text-secondary">{t("payments.reversal.restatement.amount")}</dt>
      <dd className="text-right">
        <MoneyAmount value={request.amount} emphasis="strong" />
      </dd>
      <dt className="text-text-secondary">{t("payments.reversal.restatement.reason")}</dt>
      <dd className="whitespace-pre-wrap">{request.reason}</dd>
    </dl>
  );
}

export interface ApproveReversalDialogProps {
  readonly request: PaymentReversal;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/**
 * The approval of a reversal is an irreversible act with an effect on the ledger and, for cash, on the cashbox, so it is the F4 friction of the design system
 * (docs/ui-ux/04, section 8): the consequence and the reason of the request are in view, and the person types `REVERSAR` before the button enables. The
 * requester is the server refusal, told in the dialog.
 */
export function ApproveReversalDialog({ request, form, onClose }: ApproveReversalDialogProps) {
  const { t } = useAdminText();
  return (
    <DestructiveConfirmDialog
      open
      title={t("payments.reversal.approve.title")}
      description={t("payments.reversal.approve.description")}
      consequence={t("payments.reversal.approve.consequence")}
      confirmationWord={REVERSAL_CONFIRMATION_WORD}
      confirmLabel={t("payments.reversal.approve.submit")}
      cancelLabel={t("resource.cancel")}
      submitting={form.submitting}
      statusMessage={form.liveMessage}
      {...(form.alert === undefined
        ? {}
        : {
            error: form.alert.message,
            ...(form.alert.traceId === undefined ? {} : { errorDetail: t("resource.trace", { traceId: form.alert.traceId }) }),
          })}
      errorRef={form.alertRef}
      onConfirm={form.onSubmit}
      onCancel={onClose}
    >
      <Restatement request={request} />
    </DestructiveConfirmDialog>
  );
}

export interface RejectReversalDialogProps {
  readonly request: PaymentReversal;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/** The explicit rejection of a reversal: it restates the request and asks for the reason (20 to 500 characters). Nothing is posted. */
export function RejectReversalDialog({ request, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: RejectReversalDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("payments.reversal.reject.title")}
      description={t("payments.reversal.reject.description")}
      submitLabel={t("payments.reversal.reject.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
      <TextAreaField
        label={t("payments.reversal.reject.reason")}
        controlId={REVERSAL_REJECT_REASON_ID}
        required
        maxLength={REVERSAL_REASON_MAX}
        description={t("payments.reversal.reject.reasonHelp", { min: REVERSAL_REASON_MIN, max: REVERSAL_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}
