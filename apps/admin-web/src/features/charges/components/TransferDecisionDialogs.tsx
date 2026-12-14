import { Alert, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { CreditTransfer } from "../charges-types.ts";
import { TRANSFER_REASON_MAX, TRANSFER_REASON_MIN, TRANSFER_REJECT_REASON_ID } from "../credit-transfer-model.ts";

/** What the person is deciding, restated from the request as the server holds it, so the decision is never blind: who gives, who receives, how much and why. */
function Restatement({ request }: { readonly request: CreditTransfer }) {
  const { t } = useAdminText();
  return (
    <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("charges.transfer.restatement.from")}</dt>
      <dd>{request.fromStudentCode ?? t("charges.transfer.list.noValue")}</dd>
      <dt className="text-text-secondary">{t("charges.transfer.restatement.to")}</dt>
      <dd>{request.toStudentCode ?? t("charges.transfer.list.noValue")}</dd>
      <dt className="text-text-secondary">{t("charges.transfer.restatement.amount")}</dt>
      <dd className="text-right">
        <MoneyAmount value={request.amount} emphasis="strong" />
      </dd>
      <dt className="text-text-secondary">{t("charges.transfer.restatement.reason")}</dt>
      <dd className="whitespace-pre-wrap">{request.reason}</dd>
    </dl>
  );
}

export interface ApproveTransferDialogProps {
  readonly request: CreditTransfer;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/**
 * The approval of a transfer moves money between two students: the ledger gets an entry and the open charges of the sibling are paid at once. So the
 * consequence and the reason of the request are in view and the confirmation is explicit. The requester is the server refusal, told in the dialog.
 */
export function ApproveTransferDialog({ request, form, onClose }: ApproveTransferDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.transfer.approve.title")}
      description={t("charges.transfer.approve.description")}
      submitLabel={t("charges.transfer.approve.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
      <Alert variant="warning">
        <p>{t("charges.transfer.approve.consequence")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}

export interface RejectTransferDialogProps {
  readonly request: CreditTransfer;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/** The explicit rejection of a transfer: it restates the request and asks for the reason (20 to 500 characters). Nothing is posted. */
export function RejectTransferDialog({ request, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: RejectTransferDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.transfer.reject.title")}
      description={t("charges.transfer.reject.description")}
      submitLabel={t("charges.transfer.reject.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <Restatement request={request} />
      <TextAreaField
        label={t("charges.transfer.reject.reason")}
        controlId={TRANSFER_REJECT_REASON_ID}
        required
        maxLength={TRANSFER_REASON_MAX}
        description={t("charges.transfer.reject.reasonHelp", { min: TRANSFER_REASON_MIN, max: TRANSFER_REASON_MAX })}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}
