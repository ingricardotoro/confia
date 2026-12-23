import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import type { CreditNote } from "../../shared/api/invoicing-operations.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import type { AccessFieldSpec } from "../../shared/forms/use-access-form.ts";
import { ConfirmCreditNoteDialog } from "./components/ConfirmCreditNoteDialog.tsx";
import { IssueCreditNoteDialog } from "./components/IssueCreditNoteDialog.tsx";
import { creditNoteFailureOf, sentFieldsOf } from "./credit-note-failure.ts";
import { controlIdOf, CREDIT_NOTE_REASONS, creditedLinesOf, creditNoteRequestOf, lineFieldOf, validateCreditNote } from "./credit-note-model.ts";
import type { Invoice } from "./invoicing-types.ts";
import { useIssueCreditNote } from "./use-credit-note-queries.ts";

export interface IssueCreditNoteContainerProps {
  readonly invoice: Pick<Invoice, "id" | "number" | "lines">;
  readonly onClose: () => void;
  /** The server issued the note; the invoice, the payments and the statements are already read again. */
  readonly onIssued: (note: CreditNote) => void;
}

/**
 * The behavior of the issuance of a credit note, in two steps that share one form: the first asks how much is credited of each line (bounded by what the server
 * says is left of it) and why, and does not send anything; the second restates it and sends the request once. The `Idempotency-Key` belongs to the issuance the
 * person confirmed: it is made once and travels again unchanged while the outcome is unknown (the network failed, the answer made no sense, the server failed),
 * so a retry never takes a second number, and it is renewed after a definite refusal and whenever what is sent changed. The key is kept here, above both
 * steps, so going back to edit and confirming the same request again does not make a new one. Nothing is optimistic: what is shown afterwards is what the server sent.
 */
export function IssueCreditNoteContainer({ invoice, onClose, onIssued }: IssueCreditNoteContainerProps) {
  const { t } = useAdminText();
  const issuing = useIssueCreditNote();
  const [step, setStep] = useState<"edit" | "confirm">("edit");

  const specs: Record<string, AccessFieldSpec> = {
    ...Object.fromEntries(invoice.lines.map((line) => [lineFieldOf(line.lineNumber), { controlId: controlIdOf(lineFieldOf(line.lineNumber)), initialValue: "" }])),
    reason: { controlId: controlIdOf("reason"), initialValue: "" },
    reasonText: { controlId: controlIdOf("reasonText"), initialValue: "", normalize: (raw: string) => raw.trim() },
  };

  const edit = useAccessForm<string>({
    fields: specs,
    validate: (values) => validateCreditNote(values, invoice.lines),
    // Nothing is sent: the first step only passes the checks and asks for the confirmation.
    submit: () => {
      setStep("confirm");
      return Promise.resolve(undefined);
    },
    waitingKey: "invoicing.creditNotes.form.sending",
  });

  // The lines of the request, so a field error of the server lands on the line it was sent for.
  const sentFields = sentFieldsOf(creditNoteRequestOf(edit.values, invoice.lines).lines.map((line) => line.lineNumber));
  const decide = useDecisionIntent(creditNoteFailureOf(sentFields));

  const confirm = useAccessForm<never>({
    fields: {},
    validate: () => ({}),
    submit: () => {
      const body = creditNoteRequestOf(edit.values, invoice.lines);
      let issued: CreditNote | undefined;
      return decide(
        JSON.stringify(["credit-note", invoice.id, body]),
        async (idempotencyKey) => {
          issued = await issuing.mutateAsync({ invoiceId: invoice.id, body, idempotencyKey });
        },
        () => {
          if (issued !== undefined) onIssued(issued);
        },
      );
    },
    waitingKey: "invoicing.creditNotes.confirm.sending",
  });

  const reasons = CREDIT_NOTE_REASONS.map((reason) => ({ value: reason, label: t(`invoicing.creditNotes.reasons.${reason}`) }));

  if (step === "confirm") {
    const reason = edit.values.reason ?? "";
    return (
      <ConfirmCreditNoteDialog
        invoiceNumber={invoice.number}
        credited={creditedLinesOf(edit.values, invoice.lines)}
        reason={reasons.find((option) => option.value === reason)?.label ?? ""}
        reasonText={(edit.values.reasonText ?? "").trim()}
        form={confirm}
        onBack={() => {
          setStep("edit");
        }}
        onClose={onClose}
      />
    );
  }

  return (
    <IssueCreditNoteDialog
      invoiceNumber={invoice.number}
      lines={invoice.lines}
      values={edit.values}
      errors={edit.fieldErrors}
      reasons={reasons}
      form={edit}
      onChange={edit.onChange}
      onBlur={edit.onBlur}
      onClose={onClose}
    />
  );
}
