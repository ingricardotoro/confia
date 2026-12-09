import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { ApproveReversalDialog, REVERSAL_REJECT_REASON_ID, RejectReversalDialog } from "./components/ReversalDecisionDialogs.tsx";
import type { PaymentReversal } from "./payments-types.ts";
import { reversalFailureOf } from "./reversal-failure.ts";
import { reversalReasonOf } from "./reversal-model.ts";
import { useApprovePaymentReversal, useRejectPaymentReversal } from "./use-reversal-queries.ts";

export interface ReversalDecisionContainerProps {
  /** The request as the screen read it. */
  readonly request: PaymentReversal;
  readonly onClose: () => void;
  /** The server confirmed and the requests (and, after an approval, the payments, the charges, the statements and the cashbox) are already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the approval of a reversal: the request is sent once, with no body, and every refusal of the server is told in the dialog (the person who
 * requested it cannot approve it, a request already decided or expired, a cash session that is no longer open, an expected cash that would drop below zero,
 * a person without the permission). It moves money (the server posts the reversal in the ledger), so nothing is optimistic and the `Idempotency-Key`
 * belongs to the approval the person made: it travels again unchanged if the answer never arrived. The typed word is the dialog's and never leaves it.
 */
export function ApprovePaymentReversalContainer({ request, onClose, onDecided }: ReversalDecisionContainerProps) {
  const approving = useApprovePaymentReversal();
  const decide = useDecisionIntent(reversalFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () =>
      decide(JSON.stringify(["approve", request.id]), (idempotencyKey) => approving.mutateAsync({ id: request.id, body: undefined, idempotencyKey }), onDecided),
    waitingKey: "payments.reversal.approve.sending",
  });

  return <ApproveReversalDialog request={request} form={form} onClose={onClose} />;
}

/** The behavior of the rejection: a reason of 20 to 500 characters is required, the request is sent once with it, and every refusal is told in the dialog. */
export function RejectPaymentReversalContainer({ request, onClose, onDecided }: ReversalDecisionContainerProps) {
  const rejecting = useRejectPaymentReversal();
  const decide = useDecisionIntent(reversalFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: REVERSAL_REJECT_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = reversalReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["reject", request.id, body]), (idempotencyKey) => rejecting.mutateAsync({ id: request.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "payments.reversal.reject.sending",
  });

  return (
    <RejectReversalDialog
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
