import type { CaiRange } from "../../shared/api/invoicing-operations.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { CaiRangeForm } from "./components/CaiRangeForm.tsx";
import {
  CAI_RANGE_CONTROL_IDS,
  crossFieldIssues,
  initialCaiRangeValues,
  saveOf,
  validateCaiRange,
  type CaiRangeField,
} from "./cai-range-form.ts";
import { caiRangeFailureOf } from "./invoicing-failure.ts";
import { useCaiRangeRegister } from "./use-invoicing-queries.ts";

export interface CaiRangeFormContainerProps {
  /** The server confirmed and the ranges are already read again. */
  readonly onRegistered: (range: CaiRange) => void;
  readonly onClose: () => void;
}

/**
 * The behavior of the registration form: validate before sending (each field, then the two rules between fields), send once, and turn a
 * failure into what the form shows (an overlap under the first number, a refusal in the alert). What was typed is kept after a failure.
 */
export function CaiRangeFormContainer({ onRegistered, onClose }: CaiRangeFormContainerProps) {
  const register = useCaiRangeRegister();
  const form = useAccessForm<CaiRangeField>({
    fields: fieldSpecs(CAI_RANGE_CONTROL_IDS, initialCaiRangeValues(), ["cai", "establishmentCode", "emissionPointCode", "rangeFrom", "rangeTo"]),
    validate: validateCaiRange,
    submit: async (values) => {
      const between = crossFieldIssues(values);
      if (between.length > 0) return { kind: "fields", errors: between };
      try {
        onRegistered(await register.mutateAsync(saveOf(values)));
        return undefined;
      } catch (error) {
        return caiRangeFailureOf(error);
      }
    },
    waitingKey: "invoicing.caiRanges.form.sending",
  });

  return <CaiRangeForm values={form.values} fieldErrors={form.fieldErrors} form={form} onChange={form.onChange} onBlur={form.onBlur} onClose={onClose} />;
}
