import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { ApproveTransferDialog, RejectTransferDialog } from "./components/TransferDecisionDialogs.tsx";
import type { CreditTransfer } from "./charges-types.ts";
import { transferFailureOf } from "./credit-transfer-failure.ts";
import { TRANSFER_REJECT_REASON_ID, transferReasonOf } from "./credit-transfer-model.ts";
import { useApproveCreditTransfer, useRejectCreditTransfer } from "./use-credit-transfer-queries.ts";

export interface TransferDecisionContainerProps {
  /** The request as the screen read it. */
  readonly request: CreditTransfer;
  readonly onClose: () => void;
  /** The server confirmed and what the decision changes is already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the approval of a transfer: sent once, with no body, and every refusal of the server is told in the dialog (the person who requested it
 * cannot approve it, a request already decided or expired, an amount the credit or the debt no longer reaches, a person without the permission). It moves
 * money (the server posts the transfer in the ledger), so nothing is optimistic and the `Idempotency-Key` belongs to the approval the person made: it travels
 * again unchanged if the answer never arrived, and it is renewed after a definite refusal.
 */
export function ApproveCreditTransferContainer({ request, onClose, onDecided }: TransferDecisionContainerProps) {
  const approving = useApproveCreditTransfer();
  const decide = useDecisionIntent(transferFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => decide(JSON.stringify(["approve-transfer", request.id]), (idempotencyKey) => approving.mutateAsync({ id: request.id, body: undefined, idempotencyKey }), onDecided),
    waitingKey: "charges.transfer.approve.sending",
  });

  return <ApproveTransferDialog request={request} form={form} onClose={onClose} />;
}

/** The behavior of the rejection: a reason of 20 to 500 characters is required, the request is sent once with it, and every refusal is told in the dialog. */
export function RejectCreditTransferContainer({ request, onClose, onDecided }: TransferDecisionContainerProps) {
  const rejecting = useRejectCreditTransfer();
  const decide = useDecisionIntent(transferFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: TRANSFER_REJECT_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = transferReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["reject-transfer", request.id, body]), (idempotencyKey) => rejecting.mutateAsync({ id: request.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "charges.transfer.reject.sending",
  });

  return (
    <RejectTransferDialog
      request={request}
      reason={form.values.reason}
      reasonError={form.fieldErrors.reason}
      form={form}
      onReasonChange={(reason) => {
        form.onChange("reason", reason);
      }}
      onReasonBlur={() => {
        form.onBlur("reason");
      }}
      onClose={onClose}
    />
  );
}
