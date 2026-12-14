import { MoneyAmount, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatIsoDate } from "../../../shared/format/format-date.ts";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { CreditLine, CurrencyCredit } from "../charges-types.ts";

export interface ApplyCreditDialogProps {
  /** The credit of the currency to apply, as the server computed it for this moment. */
  readonly credit: CurrencyCredit;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/**
 * The explicit confirmation of the application of credit (docs/ui-ux/04: the remainder is never shared out on its own). It restates what would be applied and
 * what would stay in favor, and lists the charges that would receive it in the order the server would apply it. Every figure is the server's, shown through the
 * money component: the browser adds, splits and rounds nothing. The server computes the application again under the lock when the person confirms.
 */
export function ApplyCreditDialog({ credit, form, onClose }: ApplyCreditDialogProps) {
  const { t } = useAdminText();
  const columns: readonly TableColumn<CreditLine>[] = [
    { id: "period", header: t("charges.credit.dialog.columns.period"), cell: (line) => line.periodLabel ?? t("charges.credit.noValue") },
    { id: "concept", header: t("charges.credit.dialog.columns.concept"), cell: (line) => line.conceptName ?? line.conceptCode ?? t("charges.credit.noConcept") },
    { id: "dueOn", header: t("charges.credit.dialog.columns.dueOn"), cell: (line) => (line.dueOn == null ? t("charges.credit.noValue") : formatIsoDate(line.dueOn)) },
    { id: "amount", header: t("charges.credit.dialog.columns.amount"), align: "end", cell: (line) => <MoneyAmount value={line.amount} size="sm" emphasis="strong" /> },
  ];
  return (
    <ResourceFormDialog
      title={t("charges.credit.dialog.title")}
      description={t("charges.credit.dialog.description")}
      submitLabel={t("charges.credit.dialog.submit")}
      size="lg"
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("charges.credit.dialog.applicable")}</dt>
        <dd className="text-right">
          <MoneyAmount value={credit.applicable} size="sm" emphasis="strong" />
        </dd>
        <dt className="text-text-secondary">{t("charges.credit.dialog.remaining")}</dt>
        <dd className="text-right">
          <MoneyAmount value={credit.remaining} size="sm" />
        </dd>
      </dl>
      <Table
        caption={t("charges.credit.dialog.previewCaption")}
        density="compact"
        columns={columns}
        rows={credit.preview}
        getRowId={(line) => `${line.paymentId}:${line.chargeId}`}
        empty={{ title: t("charges.credit.noOpenCharges"), description: t("charges.credit.dialog.previewHelp"), action: { label: t("resource.cancel"), onAction: onClose } }}
      />
      {credit.preview.length === 0 ? null : <p className="text-sm text-text-secondary">{t("charges.credit.dialog.previewHelp")}</p>}
    </ResourceFormDialog>
  );
}
