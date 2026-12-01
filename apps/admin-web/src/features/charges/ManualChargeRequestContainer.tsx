import { useConceptLookup } from "../../shared/catalog-lookups/use-concept-lookup.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { ManualChargeRequestForm } from "./components/ManualChargeRequestForm.tsx";
import type { ManualCharge } from "./charges-types.ts";
import { manualChargeFailureOf } from "./manual-charge-failure.ts";
import { MANUAL_CHARGE_CONTROL_IDS, initialManualChargeValues, requestBodyOf, validateManualCharge, type ManualChargeField } from "./manual-charge-model.ts";
import { useRequestManualCharge } from "./use-manual-charge-queries.ts";

export interface ManualChargeRequestContainerProps {
  /** The student whose charges the person is looking at: the request is for them. */
  readonly studentId: string;
  /** How that student is named (the address only holds the id). */
  readonly studentLabel: string;
  readonly onClose: () => void;
  /** The server accepted the request: it is pending, with the tax and the total it computed, and the requests are already read again. */
  readonly onRequested: (request: ManualCharge) => void;
}

/**
 * The behavior of the request of a manual charge: validate before sending, send once, and turn a refusal of the server into what the form shows (a
 * student with no enrollment, a tax that cannot be applied, a field the server judged). The `Idempotency-Key` belongs to the request the person made:
 * it travels again unchanged while the outcome is unknown (the network failed, the answer made no sense), so a retry never makes a second request,
 * and it is renewed after a definite refusal and whenever what is sent changed. Nothing is optimistic: the pending request shown afterwards is the
 * server's answer, with the tax and the total it computed.
 */
export function ManualChargeRequestContainer({ studentId, studentLabel, onClose, onRequested }: ManualChargeRequestContainerProps) {
  const requesting = useRequestManualCharge();
  const concepts = useConceptLookup();
  const decide = useDecisionIntent(manualChargeFailureOf);

  const form = useAccessForm<ManualChargeField>({
    fields: fieldSpecs(MANUAL_CHARGE_CONTROL_IDS, initialManualChargeValues(), ["amount", "periodStart", "dueOn", "reason"]),
    validate: validateManualCharge,
    submit: (values) => {
      const body = requestBodyOf(values, studentId);
      const answer: { request?: ManualCharge } = {};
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
    waitingKey: "charges.manualCharge.request.sending",
  });

  // A concept that is not active is never offered: the server refuses it.
  const options = concepts.rows.filter((row) => row.isActive).map((row) => ({ value: row.id, label: row.name }));

  return (
    <ManualChargeRequestForm
      values={form.values}
      fieldErrors={form.fieldErrors}
      form={form}
      studentLabel={studentLabel}
      conceptOptions={options}
      lookupFailure={concepts.failed ? { onRetry: concepts.retry } : undefined}
      noConcepts={!concepts.loading && !concepts.failed && options.length === 0}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
