import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { ApproveManualChargeDialog, MANUAL_CHARGE_REJECT_REASON_ID, RejectManualChargeDialog } from "./components/ManualChargeDecisionDialogs.tsx";
import type { ManualCharge } from "./charges-types.ts";
import { manualChargeFailureOf } from "./manual-charge-failure.ts";
import { manualChargeReasonOf } from "./manual-charge-model.ts";
import { useApproveManualCharge, useRejectManualCharge } from "./use-manual-charge-queries.ts";

export interface ManualChargeDecisionContainerProps {
  /** The request as the screen read it. */
  readonly request: ManualCharge;
  readonly onClose: () => void;
  /** The server confirmed and the requests (and, after an approval, the charges and the statements) are already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the approval of a manual charge: the request is sent once, with no body, and every refusal of the server is told in the dialog (the
 * person who requested it cannot approve it, a request already decided or expired, a tax that changed, a person without the permission). It moves money
 * (the server creates the charge and posts it in the ledger), so nothing is optimistic and the `Idempotency-Key` belongs to the approval the person
 * made: it travels again unchanged if the answer never arrived.
 */
export function ApproveManualChargeContainer({ request, onClose, onDecided }: ManualChargeDecisionContainerProps) {
  const approving = useApproveManualCharge();
  const decide = useDecisionIntent(manualChargeFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () =>
      decide(
        JSON.stringify(["approve", request.id]),
        (idempotencyKey) => approving.mutateAsync({ id: request.id, body: undefined, idempotencyKey }),
        onDecided,
      ),
    waitingKey: "charges.manualCharge.approve.sending",
  });

  return <ApproveManualChargeDialog request={request} form={form} onClose={onClose} />;
}

/** The behavior of the rejection: a reason of 20 to 500 characters is required, the request is sent once with it, and every refusal is told in the dialog. */
export function RejectManualChargeContainer({ request, onClose, onDecided }: ManualChargeDecisionContainerProps) {
  const rejecting = useRejectManualCharge();
  const decide = useDecisionIntent(manualChargeFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: MANUAL_CHARGE_REJECT_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = manualChargeReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["reject", request.id, body]), (idempotencyKey) => rejecting.mutateAsync({ id: request.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "charges.manualCharge.reject.sending",
  });

  return (
    <RejectManualChargeDialog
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
