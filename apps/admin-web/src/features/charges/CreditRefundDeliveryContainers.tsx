import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { DeliverRefundByTransferDialog, DeliverRefundInCashDialog } from "./components/RefundDeliveryDialogs.tsx";
import { refundFailureOf } from "./credit-refund-failure.ts";
import { DELIVERY_CONTROL_IDS, deliveryBodyOf, initialDeliveryValues, validateDelivery, type DeliveryField } from "./credit-refund-model.ts";
import type { RefundWriteContainerProps } from "./CreditRefundDecisionContainers.tsx";
import { useDeliverCreditRefundByTransfer, useDeliverCreditRefundInCash } from "./use-credit-refund-queries.ts";

/**
 * The behavior of the delivery of a cash refund: sent once with no body, by the cashier. The server uses the session of the cashier and refuses, with a text
 * that says what to do, when there is none open (`cash-session-not-open`) or the cash would be left below zero. It moves money (the `refund_out` movement and the
 * entry in the ledger), so nothing is optimistic and the `Idempotency-Key` belongs to the delivery the person confirmed: it travels again unchanged if the
 * answer never arrived, and it is renewed after a definite refusal.
 */
export function DeliverCreditRefundInCashContainer({ refund, onClose, onDecided }: RefundWriteContainerProps) {
  const delivering = useDeliverCreditRefundInCash();
  const decide = useDecisionIntent(refundFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => decide(JSON.stringify(["deliver-refund-cash", refund.id]), (idempotencyKey) => delivering.mutateAsync({ id: refund.id, body: undefined, idempotencyKey }), onDecided),
    waitingKey: "charges.refund.deliverCash.sending",
  });

  return <DeliverRefundInCashDialog refund={refund} form={form} onClose={onClose} />;
}

/** The behavior of the delivery of a transfer refund: the bank and the reference are required, sent once, and every refusal is told in the dialog or under its field. */
export function DeliverCreditRefundByTransferContainer({ refund, onClose, onDecided }: RefundWriteContainerProps) {
  const delivering = useDeliverCreditRefundByTransfer();
  const decide = useDecisionIntent(refundFailureOf);

  const form = useAccessForm<DeliveryField>({
    fields: fieldSpecs(DELIVERY_CONTROL_IDS, initialDeliveryValues(), ["bankName", "reference"]),
    validate: validateDelivery,
    submit: (values) => {
      const body = deliveryBodyOf(values);
      return decide(JSON.stringify(["deliver-refund-transfer", refund.id, body]), (idempotencyKey) => delivering.mutateAsync({ id: refund.id, body, idempotencyKey }), onDecided);
    },
    waitingKey: "charges.refund.deliverTransfer.sending",
  });

  return (
    <DeliverRefundByTransferDialog
      refund={refund}
      values={form.values}
      fieldErrors={form.fieldErrors}
      form={form}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
