import { MoneyAmount, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { InvoiceLine } from "../invoicing-types.ts";

export interface InvoiceLinesTableProps {
  readonly lines: readonly InvoiceLine[];
  /** The way forward of an empty table, which an invoice should never have: the payment it came from. Already translated. */
  readonly emptyAction: { readonly label: string; readonly onAction: () => void };
}

/**
 * The lines of an invoice in the order the server gave them: the description, the quantity, the unit price before discount and tax, the discount, the
 * rate (or Exento when the line has none), the tax and the total of the line. Every amount is the server own, as it arrived and with its currency: the browser
 * neither prorates the tax of a partial payment nor adds the lines up. An invoice always has a line (the database refuses a document without them), so the
 * empty state of the table is only the explicit answer to an answer that breaks that rule.
 */
export function InvoiceLinesTable({ lines, emptyAction }: InvoiceLinesTableProps) {
  const { t } = useAdminText();
  const columns: readonly TableColumn<InvoiceLine>[] = [
    { id: "description", header: t("invoicing.invoices.detail.columns.description"), cell: (row) => row.description },
    { id: "quantity", header: t("invoicing.invoices.detail.columns.quantity"), align: "end", cell: (row) => <span className="tabular-nums">{row.quantity}</span> },
    { id: "unitPrice", header: t("invoicing.invoices.detail.columns.unitPrice"), align: "end", cell: (row) => <MoneyAmount value={row.unitPrice} size="sm" /> },
    { id: "discount", header: t("invoicing.invoices.detail.columns.discount"), align: "end", cell: (row) => <MoneyAmount value={row.discountAmount} size="sm" /> },
    {
      id: "taxRate",
      header: t("invoicing.invoices.detail.columns.taxRate"),
      align: "end",
      cell: (row) =>
        row.taxRatePercent == null ? t("invoicing.invoices.detail.taxExempt") : <span className="tabular-nums">{t("invoicing.invoices.detail.taxRateValue", { rate: row.taxRatePercent })}</span>,
    },
    { id: "tax", header: t("invoicing.invoices.detail.columns.tax"), align: "end", cell: (row) => <MoneyAmount value={row.taxAmount} size="sm" /> },
    { id: "total", header: t("invoicing.invoices.detail.columns.total"), align: "end", cell: (row) => <MoneyAmount value={row.lineTotal} size="sm" emphasis="strong" /> },
    // What the credit notes leave of the line to credit, as the server says it; an answer that does not carry it shows no column.
    ...(lines.some((line) => line.uncreditedTotal !== undefined)
      ? [
          {
            id: "uncredited",
            header: t("invoicing.invoices.detail.columns.uncredited"),
            align: "end" as const,
            cell: (row: InvoiceLine) => (row.uncreditedTotal === undefined ? null : <MoneyAmount value={row.uncreditedTotal} size="sm" />),
          },
        ]
      : []),
  ];
  return (
    <Table
      stickyHeader
      captionHidden
      caption={t("invoicing.invoices.detail.linesCaption")}
      columns={columns}
      rows={lines}
      getRowId={(row) => String(row.lineNumber)}
      empty={{ title: t("invoicing.invoices.detail.linesEmptyTitle"), description: t("invoicing.invoices.detail.linesEmptyDescription"), action: emptyAction }}
    />
  );
}
