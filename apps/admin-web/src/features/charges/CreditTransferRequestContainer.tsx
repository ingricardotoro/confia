import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { TransferRequestDialog } from "./components/TransferRequestDialog.tsx";
import type { CreditSibling, CurrencyCredit } from "./charges-types.ts";
import { transferFailureOf } from "./credit-transfer-failure.ts";
import { TRANSFER_CONTROL_IDS, initialTransferValues, transferBodyOf, validateTransfer, type TransferField } from "./credit-transfer-model.ts";
import { useRequestCreditTransfer } from "./use-credit-transfer-queries.ts";

export interface CreditTransferRequestContainerProps {
  /** The student whose credit gives the amount. */
  readonly studentId: string;
  /** The credit of the currency the person chose to give, as the preview shows it. */
  readonly credit: CurrencyCredit;
  /** The siblings that owe something in that currency, as the server listed them. */
  readonly siblings: readonly CreditSibling[];
  readonly onClose: () => void;
  /** The server accepted the request: it is pending, and the requests are already read again. */
  readonly onRequested: () => void;
}

/**
 * The behavior of the request of a transfer: validate before sending, send once, and turn a refusal of the server into what the form shows (an amount that
 * the credit or the debt of the sibling does not reach, a student who is not a sibling, a field the server judged). The `Idempotency-Key` belongs to the
 * request the person made: it travels again unchanged while the outcome is unknown (the network failed, the answer made no sense), so a retry never makes a
 * second request, and it is renewed after a definite refusal and whenever what is sent changed. Nothing is optimistic: the pending request shown
 * afterwards is the server's answer.
 */
export function CreditTransferRequestContainer({ studentId, credit, siblings, onClose, onRequested }: CreditTransferRequestContainerProps) {
  const requesting = useRequestCreditTransfer();
  const decide = useDecisionIntent(transferFailureOf);

  const form = useAccessForm<TransferField>({
    fields: fieldSpecs(TRANSFER_CONTROL_IDS, initialTransferValues(), ["amount", "reason"]),
    validate: (values) => validateTransfer(values, studentId, credit.currency),
    submit: (values) => {
      const body = transferBodyOf(values, studentId, credit.currency);
      return decide(JSON.stringify(["request-transfer", body]), (idempotencyKey) => requesting.mutateAsync({ body, idempotencyKey }), onRequested);
    },
    waitingKey: "charges.transfer.request.sending",
  });

  return (
    <TransferRequestDialog
      credit={credit}
      siblings={siblings}
      values={form.values}
      fieldErrors={form.fieldErrors}
      form={form}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
