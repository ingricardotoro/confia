import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { ApproveRefundDialog, CancelRefundDialog, RejectRefundDialog } from "./components/RefundDecisionDialogs.tsx";
import type { CreditRefund } from "./charges-types.ts";
import { refundFailureOf } from "./credit-refund-failure.ts";
import { REFUND_DECISION_REASON_ID, refundReasonOf } from "./credit-refund-model.ts";
import { useApproveCreditRefund, useCancelCreditRefund, useRejectCreditRefund } from "./use-credit-refund-queries.ts";

export interface RefundWriteContainerProps {
  /** The request as the screen read it. */
  readonly refund: CreditRefund;
  readonly onClose: () => void;
  /** The server confirmed and what the write changes is already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the approval of a refund: sent once, with no body, and every refusal of the server is told in the dialog (the person who requested it cannot
 * approve it, a request already decided or expired, an amount the credit no longer reaches, a person without the permission). It reserves credit, so nothing is
 * optimistic and the `Idempotency-Key` belongs to the approval the person made: it travels again unchanged if the answer never arrived, and it is renewed after
 * a definite refusal.
 */
export function ApproveCreditRefundContainer({ refund, onClose, onDecided }: RefundWriteContainerProps) {
  const approving = useApproveCreditRefund();
  const decide = useDecisionIntent(refundFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => decide(JSON.stringify(["approve-refund", refund.id]), (idempotencyKey) => approving.mutateAsync({ id: refund.id, body: undefined, idempotencyKey }), onDecided),
    waitingKey: "charges.refund.approve.sending",
  });

  return <ApproveRefundDialog refund={refund} form={form} onClose={onClose} />;
}

/** The behavior of the rejection: a reason of 20 to 500 characters is required, the request is sent once with it, and every refusal is told in the dialog. */
export function RejectCreditRefundContainer({ refund, onClose, onDecided }: RefundWriteContainerProps) {
  const rejecting = useRejectCreditRefund();
  const decide = useDecisionIntent(refundFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: REFUND_DECISION_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = refundReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["reject-refund", refund.id, body]), (idempotencyKey) => rejecting.mutateAsync({ id: refund.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "charges.refund.reject.sending",
  });

  return (
    <RejectRefundDialog
      refund={refund}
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

/** The behavior of the cancellation of an approved refund nobody delivered: a reason of 20 to 500 characters is required and every refusal is told in the dialog. */
export function CancelCreditRefundContainer({ refund, onClose, onDecided }: RefundWriteContainerProps) {
  const cancelling = useCancelCreditRefund();
  const decide = useDecisionIntent(refundFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: REFUND_DECISION_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = refundReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["cancel-refund", refund.id, body]), (idempotencyKey) => cancelling.mutateAsync({ id: refund.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "charges.refund.cancel.sending",
  });

  return (
    <CancelRefundDialog
      refund={refund}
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
