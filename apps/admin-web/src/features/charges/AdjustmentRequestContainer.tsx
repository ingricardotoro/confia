import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { adjustmentFailureOf } from "./adjustment-failure.ts";
import { ADJUSTMENT_CONTROL_IDS, initialAdjustmentValues, requestBodyOf, validateAdjustment, type AdjustableCharge, type AdjustmentField } from "./adjustment-model.ts";
import { AdjustmentRequestForm } from "./components/AdjustmentRequestForm.tsx";
import type { Adjustment } from "./charges-types.ts";
import { useRequestAdjustment } from "./use-adjustment-queries.ts";

export interface AdjustmentRequestContainerProps {
  /** The charge the person is looking at: the request is for it, up to what is outstanding on it as the list showed it. */
  readonly charge: AdjustableCharge;
  /** How the charge is named (its concept and its month). */
  readonly chargeLabel: string;
  readonly onClose: () => void;
  /** The server accepted the request: it is pending, and the requests are already read again. */
  readonly onRequested: (request: Adjustment) => void;
}

/**
 * The behavior of the request of an adjustment: validate before sending (the amount against what is outstanding shown), send once, and turn a refusal of
 * the server into what the form shows (an amount that no longer fits, a charge that no longer admits adjustments, a field the server judged). The
 * `Idempotency-Key` belongs to the request the person made: it travels again unchanged while the outcome is unknown (the network failed, the answer made
 * no sense), so a retry never makes a second request, and it is renewed after a definite refusal and whenever what is sent changed. Nothing is optimistic:
 * the pending request shown afterwards is the server's answer.
 */
export function AdjustmentRequestContainer({ charge, chargeLabel, onClose, onRequested }: AdjustmentRequestContainerProps) {
  const requesting = useRequestAdjustment();
  const decide = useDecisionIntent(adjustmentFailureOf);

  const form = useAccessForm<AdjustmentField>({
    fields: fieldSpecs(ADJUSTMENT_CONTROL_IDS, initialAdjustmentValues(), ["amount", "reason"]),
    validate: (values) => validateAdjustment(values, charge),
    submit: (values) => {
      const body = requestBodyOf(values, charge);
      const answer: { request?: Adjustment } = {};
      return decide(
        JSON.stringify(["request", body]),
        async (idempotencyKey) => {
          answer.request = await requesting.mutateAsync({ body, idempotencyKey });
        },
        () => {
          if (answer.request !== undefined) onRequested(answer.request);
        },
      );
    },
    waitingKey: "charges.adjustment.request.sending",
  });

  return (
    <AdjustmentRequestForm
      values={form.values}
      fieldErrors={form.fieldErrors}
      form={form}
      chargeLabel={chargeLabel}
      outstanding={charge.outstanding}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
