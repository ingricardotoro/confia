import { MoneyAmount, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { CreditNoteSummary } from "../invoicing-types.ts";

export interface CreditNotesListProps {
  readonly notes: readonly CreditNoteSummary[];
  /** The address of a note, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (note: CreditNoteSummary) => string;
  readonly onOpen: (note: CreditNoteSummary) => void;
  /** The way forward of an empty list: issuing the first note when the person may, otherwise the payment the invoice came from. Already translated. */
  readonly emptyAction: { readonly label: string; readonly onAction: () => void };
}

/** The credit notes of an invoice in the order the server gave them: the number (which opens the note), when it was issued, why, and what it credited. Every amount is the server own. */
export function CreditNotesList({ notes, hrefOf, onOpen, emptyAction }: CreditNotesListProps) {
  const { t } = useAdminText();
  const columns: readonly TableColumn<CreditNoteSummary>[] = [
    {
      id: "number",
      header: t("invoicing.creditNotes.columns.number"),
      cell: (row) => (
        <a
          href={hrefOf(row)}
          aria-label={t("invoicing.creditNotes.open", { number: row.number })}
          className="font-identifier font-medium text-text-primary underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
          onClick={(event) => {
            if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            onOpen(row);
          }}
        >
          {row.number}
        </a>
      ),
    },
    { id: "issuedAt", header: t("invoicing.creditNotes.columns.issuedAt"), cell: (row) => <span className="tabular-nums">{formatInstant(row.issuedAt)}</span> },
    { id: "reason", header: t("invoicing.creditNotes.columns.reason"), cell: (row) => t(`invoicing.creditNotes.reasons.${row.reason}`) },
    { id: "total", header: t("invoicing.creditNotes.columns.total"), align: "end", cell: (row) => <MoneyAmount value={row.grandTotal} size="sm" emphasis="strong" /> },
  ];
  return (
    <Table
      captionHidden
      caption={t("invoicing.creditNotes.listCaption")}
      columns={columns}
      rows={notes}
      getRowId={(row) => row.id}
      empty={{ title: t("invoicing.creditNotes.listEmptyTitle"), description: t("invoicing.creditNotes.listEmptyDescription"), action: emptyAction }}
    />
  );
}
