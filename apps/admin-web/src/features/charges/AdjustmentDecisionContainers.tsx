import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { adjustmentFailureOf } from "./adjustment-failure.ts";
import { adjustmentReasonOf } from "./adjustment-model.ts";
import { ADJUSTMENT_REJECT_REASON_ID, ApproveAdjustmentDialog, RejectAdjustmentDialog } from "./components/AdjustmentDecisionDialogs.tsx";
import type { Adjustment } from "./charges-types.ts";
import { useApproveAdjustment, useRejectAdjustment } from "./use-adjustment-queries.ts";

export interface AdjustmentDecisionContainerProps {
  /** The request as the screen read it. */
  readonly request: Adjustment;
  readonly onClose: () => void;
  /** The server confirmed and the requests (and, after an approval, the charges and the statements) are already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the approval of an adjustment: the request is sent once, with no body, and every refusal of the server is told in the dialog (the person
 * who requested it cannot approve it, a request already decided or expired, an amount that no longer fits what is outstanding, a charge voided meanwhile,
 * a ledger with no adjustments account, a person without the permission). It moves money (the server posts the adjustment in the ledger), so nothing is
 * optimistic and the `Idempotency-Key` belongs to the approval the person made: it travels again unchanged if the answer never arrived.
 */
export function ApproveAdjustmentContainer({ request, onClose, onDecided }: AdjustmentDecisionContainerProps) {
  const approving = useApproveAdjustment();
  const decide = useDecisionIntent(adjustmentFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () =>
      decide(JSON.stringify(["approve", request.id]), (idempotencyKey) => approving.mutateAsync({ id: request.id, body: undefined, idempotencyKey }), onDecided),
    waitingKey: "charges.adjustment.approve.sending",
  });

  return <ApproveAdjustmentDialog request={request} form={form} onClose={onClose} />;
}

/** The behavior of the rejection: a reason of 20 to 500 characters is required, the request is sent once with it, and every refusal is told in the dialog. */
export function RejectAdjustmentContainer({ request, onClose, onDecided }: AdjustmentDecisionContainerProps) {
  const rejecting = useRejectAdjustment();
  const decide = useDecisionIntent(adjustmentFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: ADJUSTMENT_REJECT_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = adjustmentReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["reject", request.id, body]), (idempotencyKey) => rejecting.mutateAsync({ id: request.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "charges.adjustment.reject.sending",
  });

  return (
    <RejectAdjustmentDialog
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
