import { PageHeader, Pagination, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { OptionField } from "../../../shared/resource-screen/components/fields.tsx";
import type { ListTableState, ResourcePagination } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { INVOICE_VOID_LIST_STATUSES } from "../invoicing-search.ts";
import type { InvoiceVoidRequest } from "../invoicing-types.ts";
import { InvoiceVoidStatusBadge } from "./InvoiceVoidStatusBadge.tsx";

export interface InvoiceVoidRequestsViewProps {
  readonly filters: { readonly status: { readonly value: string; readonly onChange: (status: string) => void } };
  readonly rows: readonly InvoiceVoidRequest[];
  readonly table: ListTableState;
  readonly pagination: ResourcePagination;
  /** The address of a request, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (row: InvoiceVoidRequest) => string;
  readonly onOpen: (row: InvoiceVoidRequest) => void;
}

/**
 * The inbox of requests to void an invoice as the server pages, filters and orders them: the invoice (a link to the request), when it was requested, the
 * reason of the catalog and the state. A row opens its detail, where a pending request is decided. No amount is shown, so nothing here formats or compares one.
 */
export function InvoiceVoidRequestsView({ filters, rows, table, pagination, hrefOf, onOpen }: InvoiceVoidRequestsViewProps) {
  const { t } = useAdminText();
  const columns: readonly TableColumn<InvoiceVoidRequest>[] = [
    { id: "requestedAt", header: t("invoicing.voids.list.columns.requestedAt"), sortable: true, cell: (row) => <span className="tabular-nums">{formatInstant(row.requestedAt)}</span> },
    {
      id: "invoice",
      header: t("invoicing.voids.list.columns.invoice"),
      cell: (row) => (
        <a
          href={hrefOf(row)}
          aria-label={t("invoicing.voids.list.open", { number: row.invoiceNumber })}
          className="font-identifier font-medium text-text-primary underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
          onClick={(event) => {
            if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            onOpen(row);
          }}
        >
          {row.invoiceNumber}
        </a>
      ),
    },
    { id: "reason", header: t("invoicing.voids.list.columns.reason"), cell: (row) => t(`invoicing.voids.reasons.${row.reason}`) },
    { id: "status", header: t("invoicing.voids.list.columns.status"), cell: (row) => <InvoiceVoidStatusBadge status={row.status} /> },
  ];

  return (
    <section aria-labelledby="invoice-voids-heading" className="flex flex-col gap-3">
      <PageHeader title={t("invoicing.voids.list.heading")} headingLevel={2} headingId="invoice-voids-heading" description={t("invoicing.voids.list.description")} />
      <div role="group" aria-label={t("resource.filters")} className="flex flex-wrap items-end gap-x-3 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface px-3 py-2">
        <OptionField
          label={t("invoicing.voids.list.filterStatus")}
          controlId="invoice-voids-status"
          value={filters.status.value}
          placeholder={t("resource.allOption")}
          options={INVOICE_VOID_LIST_STATUSES.map((status) => ({ value: status, label: t(`invoicing.voids.statuses.${status}`) }))}
          onChange={filters.status.onChange}
        />
      </div>
      <Table stickyHeader captionHidden {...table} caption={t("invoicing.voids.list.caption")} columns={columns} rows={rows} getRowId={(row) => row.id} />
      <Pagination page={pagination.page} size={pagination.size} total={pagination.total} onPageChange={pagination.onPageChange} disabled={pagination.busy} />
    </section>
  );
}
