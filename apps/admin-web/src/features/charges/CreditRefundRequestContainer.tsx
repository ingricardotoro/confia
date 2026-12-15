import { useAdminText } from "../../i18n/use-admin-text.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { RefundRequestDialog, type RefundGuardiansState } from "./components/RefundRequestDialog.tsx";
import type { CurrencyCredit } from "./charges-types.ts";
import { refundFailureOf } from "./credit-refund-failure.ts";
import { REFUND_CONTROL_IDS, initialRefundValues, refundBodyOf, validateRefund, type RefundField } from "./credit-refund-model.ts";
import { useRefundGuardians, useRequestCreditRefund } from "./use-credit-refund-queries.ts";

export interface CreditRefundRequestContainerProps {
  /** The student whose credit is given back. */
  readonly studentId: string;
  /** The credit of the currency the person chose to refund, as the preview shows it. */
  readonly credit: CurrencyCredit;
  readonly onClose: () => void;
  /** The server accepted the request: it is pending, and the requests are already read again. */
  readonly onRequested: () => void;
}

/**
 * The behavior of the request of a refund: read the current guardians of the student, validate before sending, send once, and turn a refusal of the server into
 * what the form shows (an amount the credit does not reach, a person who is not a current guardian, a field the server judged). The `Idempotency-Key` belongs to
 * the request the person made: it travels again unchanged while the outcome is unknown (the network failed, the answer made no sense), so a retry never makes a
 * second request, and it is renewed after a definite refusal and whenever what is sent changed. Nothing is optimistic: the pending request shown afterwards is
 * the server's answer.
 */
export function CreditRefundRequestContainer({ studentId, credit, onClose, onRequested }: CreditRefundRequestContainerProps) {
  const { t } = useAdminText();
  const requesting = useRequestCreditRefund();
  const decide = useDecisionIntent(refundFailureOf);
  const links = useRefundGuardians(studentId, true);

  const form = useAccessForm<RefundField>({
    fields: fieldSpecs(REFUND_CONTROL_IDS, initialRefundValues(), ["amount", "reason"]),
    validate: (values) => validateRefund(values, studentId, credit.currency),
    submit: (values) => {
      const body = refundBodyOf(values, studentId, credit.currency);
      return decide(JSON.stringify(["request-refund", body]), (idempotencyKey) => requesting.mutateAsync({ body, idempotencyKey }), onRequested);
    },
    waitingKey: "charges.refund.request.sending",
  });

  function guardiansOf(): RefundGuardiansState {
    if (links.data !== undefined) {
      return {
        kind: "ready",
        guardians: links.data.links.map((link) => ({ id: link.guardianId, name: `${link.guardianFirstName} ${link.guardianLastName}`, code: link.guardianCode })),
      };
    }
    if (links.isError) {
      const failure = loadFailureOf(links.error);
      return {
        kind: "error",
        message: [t("charges.refund.request.guardiansFailed"), t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })]
          .filter((part) => part !== "")
          .join(" "),
        onRetry: () => void links.refetch(),
      };
    }
    return { kind: "loading" };
  }

  return (
    <RefundRequestDialog
      credit={credit}
      guardians={guardiansOf()}
      values={form.values}
      fieldErrors={form.fieldErrors}
      form={form}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
