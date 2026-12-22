import { useAdminText } from "../../i18n/use-admin-text.ts";
import type { Invoice } from "../../shared/api/invoicing-operations.ts";
import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { useDecisionIntent } from "../../shared/forms/use-decision-intent.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { EMISSION_POINT_ID, IssueInvoiceDialog } from "./components/IssueInvoiceDialog.tsx";
import { invoiceFailureOf } from "./invoice-failure.ts";
import type { EmissionPoint } from "./invoice-model.ts";
import type { Payment } from "./payments-types.ts";
import { useIssueInvoice } from "./use-invoice-queries.ts";

export interface IssueInvoiceContainerProps {
  /** The confirmed payment the person is looking at. */
  readonly payment: Payment;
  /** The active emission points of invoices, at least one. */
  readonly emissionPoints: readonly EmissionPoint[];
  readonly onClose: () => void;
  /** The server issued the invoice; the payment, the invoices and the ranges are already read again. */
  readonly onIssued: (invoice: Invoice) => void;
}

/**
 * The behavior of the issuance of an invoice: the emission point is chosen (preselected only when there is exactly one), the request is sent once, and every
 * refusal of the server is told in the dialog. The `Idempotency-Key` belongs to the issuance the person confirmed: it is made once and travels again unchanged
 * while the outcome is unknown (the network failed, the answer made no sense, the server failed), so a retry never takes a second number, and it is renewed after a
 * definite refusal and whenever what is sent changed. Nothing is optimistic: the invoice shown afterwards is the one the server sent.
 */
export function IssueInvoiceContainer({ payment, emissionPoints, onClose, onIssued }: IssueInvoiceContainerProps) {
  const { t } = useAdminText();
  const issuing = useIssueInvoice();
  const decide = useDecisionIntent(invoiceFailureOf);
  const options = emissionPoints.map((point) => ({
    value: point.value,
    label: t("payments.invoice.issueDialog.option", { establishment: point.establishmentCode, emissionPoint: point.emissionPointCode, cai: point.cai }),
  }));

  const form = useAccessForm<"emissionPoint">({
    fields: fieldSpecs({ emissionPoint: EMISSION_POINT_ID }, { emissionPoint: emissionPoints.length === 1 ? (emissionPoints[0]?.value ?? "") : "" }, []),
    validate: (values) => (emissionPoints.some((point) => point.value === values.emissionPoint) ? {} : { emissionPoint: "required" }),
    submit: (values) => {
      const point = emissionPoints.find((candidate) => candidate.value === values.emissionPoint);
      if (point === undefined) return Promise.resolve({ kind: "unexpected" });
      const body = { paymentId: payment.id, establishmentCode: point.establishmentCode, emissionPointCode: point.emissionPointCode };
      let issued: Invoice | undefined;
      return decide(
        JSON.stringify(["issue-invoice", body]),
        async (idempotencyKey) => {
          issued = await issuing.mutateAsync({ body, idempotencyKey });
        },
        () => {
          if (issued !== undefined) onIssued(issued);
        },
      );
    },
    waitingKey: "payments.invoice.issueDialog.sending",
  });

  return (
    <IssueInvoiceDialog
      payment={payment}
      emissionPoints={options}
      emissionPoint={form.values.emissionPoint}
      emissionPointError={form.fieldErrors.emissionPoint}
      form={form}
      onEmissionPointChange={(value) => {
        form.onChange("emissionPoint", value);
      }}
      onEmissionPointBlur={() => {
        form.onBlur("emissionPoint");
      }}
      onClose={onClose}
    />
  );
}
