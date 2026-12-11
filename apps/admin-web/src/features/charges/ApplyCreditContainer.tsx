import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { ApplyCreditDialog } from "./components/ApplyCreditDialog.tsx";
import type { CurrencyCredit } from "./charges-types.ts";
import { creditFailureOf } from "./credit-failure.ts";
import { useApplyStudentCredit } from "./use-credit-queries.ts";

export interface ApplyCreditContainerProps {
  readonly studentId: string;
  /** The credit of the currency the person chose to apply, as the preview shows it. */
  readonly credit: CurrencyCredit;
  readonly onClose: () => void;
  /** The server applied the credit and the statement, the charges and the credit are already read again. */
  readonly onApplied: () => void;
}

/**
 * The behavior of the application of credit: one request, sent once, whose refusals the dialog tells (nothing left to apply, a key already used for another
 * request, a person without the permission). The `Idempotency-Key` belongs to the application the person confirmed: it travels again unchanged while the
 * outcome is unknown (the network failed, the answer made no sense), so a retry never applies twice, and it is renewed after a definite refusal. The dialog
 * cannot be dismissed while it is sending, and nothing is optimistic: what the screen shows afterwards is the server's.
 */
export function ApplyCreditContainer({ studentId, credit, onClose, onApplied }: ApplyCreditContainerProps) {
  const applying = useApplyStudentCredit();
  const decide = useDecisionIntent(creditFailureOf);

  const form = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => {
      const body = { studentId, currency: credit.currency };
      return decide(JSON.stringify(["apply-credit", body]), (idempotencyKey) => applying.mutateAsync({ body, idempotencyKey }), onApplied);
    },
    waitingKey: "charges.credit.dialog.sending",
  });

  return <ApplyCreditDialog credit={credit} form={form} onClose={onClose} />;
}
