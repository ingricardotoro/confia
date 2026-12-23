import { MoneyAmount, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CreditNoteLine } from "../invoicing-types.ts";

export interface CreditNoteLinesTableProps {
  readonly lines: readonly CreditNoteLine[];
  /** The way forward of an empty table, which a note should never have: the invoice it corrects. Already translated. */
  readonly emptyAction: { readonly label: string; readonly onAction: () => void };
}

/**
 * The lines of a credit note in the order the server gave them: what each credits, the line of the invoice it corrects, the quantity, the unit price, the discount,
 * the rate (or Exento), the tax and the total of the line. Every amount is the server own, as it arrived and with its currency: the browser neither prorates the
 * tax of a partial credit nor adds the lines up. A note always has a line (the database refuses a document without them), so the empty state is only the explicit
 * answer to an answer that breaks that rule.
 */
export function CreditNoteLinesTable({ lines, emptyAction }: CreditNoteLinesTableProps) {
  const { t } = useAdminText();
  const columns: readonly TableColumn<CreditNoteLine>[] = [
    { id: "description", header: t("invoicing.creditNotes.detail.columns.description"), cell: (row) => row.description },
    { id: "originalLine", header: t("invoicing.creditNotes.detail.columns.originalLine"), align: "end", cell: (row) => <span className="tabular-nums">{row.originalLineNumber}</span> },
    { id: "quantity", header: t("invoicing.creditNotes.detail.columns.quantity"), align: "end", cell: (row) => <span className="tabular-nums">{row.quantity}</span> },
    { id: "unitPrice", header: t("invoicing.creditNotes.detail.columns.unitPrice"), align: "end", cell: (row) => <MoneyAmount value={row.unitPrice} size="sm" /> },
    { id: "discount", header: t("invoicing.creditNotes.detail.columns.discount"), align: "end", cell: (row) => <MoneyAmount value={row.discountAmount} size="sm" /> },
    {
      id: "taxRate",
      header: t("invoicing.creditNotes.detail.columns.taxRate"),
      align: "end",
      cell: (row) =>
        row.taxRatePercent == null ? t("invoicing.creditNotes.detail.taxExempt") : <span className="tabular-nums">{t("invoicing.creditNotes.detail.taxRateValue", { rate: row.taxRatePercent })}</span>,
    },
    { id: "tax", header: t("invoicing.creditNotes.detail.columns.tax"), align: "end", cell: (row) => <MoneyAmount value={row.taxAmount} size="sm" /> },
    { id: "total", header: t("invoicing.creditNotes.detail.columns.total"), align: "end", cell: (row) => <MoneyAmount value={row.lineTotal} size="sm" emphasis="strong" /> },
  ];
  return (
    <Table
      stickyHeader
      captionHidden
      caption={t("invoicing.creditNotes.detail.linesCaption")}
      columns={columns}
      rows={lines}
      getRowId={(row) => String(row.lineNumber)}
      empty={{ title: t("invoicing.creditNotes.detail.linesEmptyTitle"), description: t("invoicing.creditNotes.detail.linesEmptyDescription"), action: emptyAction }}
    />
  );
}
