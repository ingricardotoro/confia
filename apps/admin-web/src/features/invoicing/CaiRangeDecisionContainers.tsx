import type { CaiRange } from "../../shared/api/invoicing-operations.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { validateSuspension } from "./cai-range-form.ts";
import { ActivateCaiRangeDialog, SuspendCaiRangeDialog, SUSPENSION_REASON_ID } from "./components/CaiRangeDecisionDialogs.tsx";
import { caiRangeFailureOf } from "./invoicing-failure.ts";
import { useCaiRangeActivate, useCaiRangeSuspend } from "./use-invoicing-queries.ts";

export interface DecisionContainerProps {
  readonly range: CaiRange;
  readonly onClose: () => void;
  /** The server confirmed and the range is already read again. */
  readonly onDecided: () => void;
}

/**
 * The behavior of the activation: the request is sent once (the dialog is busy until the answer arrives), and every refusal of the server is
 * told in the dialog: the registrant, a range that is no longer pending, one past its deadline, another active range, a missing permission.
 */
export function ActivateCaiRangeContainer({ range, onClose, onDecided }: DecisionContainerProps) {
  const activate = useCaiRangeActivate();
  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: async () => {
      try {
        await activate.mutateAsync({ id: range.id });
        onDecided();
        return undefined;
      } catch (error) {
        return caiRangeFailureOf(error);
      }
    },
    waitingKey: "invoicing.caiRanges.activate.sending",
  });

  return <ActivateCaiRangeDialog range={range} form={form} onClose={onClose} />;
}

/** The behavior of the suspension: a reason of up to 500 characters is required, the request is sent once, and every refusal is told in the dialog. */
export function SuspendCaiRangeContainer({ range, onClose, onDecided }: DecisionContainerProps) {
  const suspend = useCaiRangeSuspend();
  const form = useAccessForm<"reason">({
    fields: fieldSpecs({ reason: SUSPENSION_REASON_ID }, { reason: "" }, ["reason"]),
    validate: validateSuspension,
    submit: async (values) => {
      try {
        await suspend.mutateAsync({ id: range.id, body: { reason: values.reason } });
        onDecided();
        return undefined;
      } catch (error) {
        return caiRangeFailureOf(error);
      }
    },
    waitingKey: "invoicing.caiRanges.suspend.sending",
  });

  return (
    <SuspendCaiRangeDialog
      range={range}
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
