import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { REVERSAL_REQUEST_REASON_ID, ReversalRequestForm } from "./components/ReversalRequestForm.tsx";
import type { Payment } from "./payments-types.ts";
import { reversalFailureOf } from "./reversal-failure.ts";
import { reversalReasonOf } from "./reversal-model.ts";
import { useRequestPaymentReversal } from "./use-reversal-queries.ts";

export interface ReversalRequestContainerProps {
  /** The confirmed payment the person is looking at: the request is for all of it. */
  readonly payment: Payment;
  readonly onClose: () => void;
  /** The server accepted the request: it is pending, and the payments (with their requests) are already read again. */
  readonly onRequested: () => void;
}

/**
 * The behavior of the request of a reversal: validate the reason before sending, send once, and turn a refusal of the server into what the form shows (a
 * payment that is no longer reversible, one that already has a request, a cash session that is no longer open). The `Idempotency-Key` belongs to the request
 * the person made: it travels again unchanged while the outcome is unknown (the network failed, the answer made no sense), so a retry never makes a second
 * request, and it is renewed after a definite refusal and whenever what is sent changed. Nothing is optimistic: the pending request shown afterwards is
 * the server's answer.
 */
export function ReversalRequestContainer({ payment, onClose, onRequested }: ReversalRequestContainerProps) {
  const requesting = useRequestPaymentReversal();
  const decide = useDecisionIntent(reversalFailureOf);

  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: REVERSAL_REQUEST_REASON_ID }, { reason: "" }, ["reason"]),
    validate: (values) => {
      const reason = reversalReasonOf(values.reason);
      return reason === undefined ? {} : { reason };
    },
    submit: (values) => {
      const body = { reason: values.reason.trim() };
      return decide(JSON.stringify(["request", payment.id, body]), (idempotencyKey) => requesting.mutateAsync({ paymentId: payment.id, body, idempotencyKey }), onRequested);
    },
    waitingKey: "payments.reversal.request.sending",
  });

  return (
    <ReversalRequestForm
      payment={payment}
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
