import { Alert, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatIsoDate } from "../../../shared/format/format-date.ts";
import { OptionField, type Option } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { Payment } from "../payments-types.ts";

export const EMISSION_POINT_ID = "payments-invoice-emission-point";

export interface IssueInvoiceDialogProps {
  /** The confirmed payment to invoice. */
  readonly payment: Payment;
  /** The active emission points, already worded (at least one). One is shown as text; several are chosen from. */
  readonly emissionPoints: readonly Option[];
  /** The value chosen, or empty when none is. */
  readonly emissionPoint: string;
  /** Already translated. */
  readonly emissionPointError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onEmissionPointChange: (value: string) => void;
  readonly onEmissionPointBlur: () => void;
  readonly onClose: () => void;
}

/**
 * The explicit confirmation of the issuance of an invoice (docs/ui-ux/04, section 8: a simple confirmation that says what, how much, whose and what is generated).
 * It restates the payment as the server holds it, names the emission point (or asks to choose among several, starting from none), says that the fiscal document takes the
 * next number and can never be edited, deleted or replaced, and that its fiscal values are provisional until the accountant validates them.
 */
export function IssueInvoiceDialog({ payment, emissionPoints, emissionPoint, emissionPointError, form, onEmissionPointChange, onEmissionPointBlur, onClose }: IssueInvoiceDialogProps) {
  const { t } = useAdminText();
  const only = emissionPoints.length === 1 ? emissionPoints[0] : undefined;
  return (
    <ResourceFormDialog
      title={t("payments.invoice.issueDialog.title")}
      description={t("payments.invoice.issueDialog.description")}
      submitLabel={t("payments.invoice.issueDialog.submit")}
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("payments.invoice.issueDialog.student")}</dt>
        <dd>{payment.studentCode ?? t("payments.detail.noValue")}</dd>
        <dt className="text-text-secondary">{t("payments.invoice.issueDialog.amount")}</dt>
        <dd className="text-right">
          <MoneyAmount value={payment.amount} size="sm" emphasis="strong" />
        </dd>
        <dt className="text-text-secondary">{t("payments.invoice.issueDialog.receivedOn")}</dt>
        <dd>{formatIsoDate(payment.receivedOn)}</dd>
        {only === undefined ? null : (
          <>
            <dt className="text-text-secondary">{t("payments.invoice.issueDialog.emissionPoint")}</dt>
            <dd>{only.label}</dd>
          </>
        )}
      </dl>
      {only !== undefined ? null : (
        <OptionField
          label={t("payments.invoice.issueDialog.emissionPoint")}
          controlId={EMISSION_POINT_ID}
          required
          placeholder={t("payments.invoice.issueDialog.choose")}
          description={t("payments.invoice.issueDialog.emissionPointHelp")}
          options={emissionPoints}
          value={emissionPoint}
          error={emissionPointError}
          onChange={onEmissionPointChange}
          onBlur={onEmissionPointBlur}
        />
      )}
      <p className="text-sm text-text-secondary">{t("payments.invoice.issueDialog.consequence")}</p>
      <Alert variant="warning">
        <p>{t("payments.invoice.issueDialog.provisional")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}
