import { MoneyAmount, PageHeader, Pagination, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { OptionField } from "../../../shared/resource-screen/components/fields.tsx";
import type { ListTableState, ResourcePagination } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { REVERSAL_LIST_STATUSES } from "../payments-search.ts";
import type { PaymentReversal } from "../payments-types.ts";
import { ReversalStatusBadge } from "./ReversalStatusBadge.tsx";

export interface PaymentReversalsViewProps {
  readonly filters: { readonly status: { readonly value: string; readonly onChange: (status: string) => void } };
  readonly rows: readonly PaymentReversal[];
  readonly table: ListTableState;
  readonly pagination: ResourcePagination;
  /** The address of a request, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (row: PaymentReversal) => string;
  readonly onOpen: (row: PaymentReversal) => void;
}

/**
 * The inbox of reversal requests as the server pages, filters and orders them: when each was requested, for which student (their code), the amount of
 * the payment as the server holds it and the state. A row opens its detail, where a pending request is decided. Nothing here adds, compares or rounds an amount.
 */
export function PaymentReversalsView({ filters, rows, table, pagination, hrefOf, onOpen }: PaymentReversalsViewProps) {
  const { t } = useAdminText();
  const none = t("payments.reversal.list.noValue");
  const columns: readonly TableColumn<PaymentReversal>[] = [
    {
      id: "requestedAt",
      header: t("payments.reversal.list.columns.requestedAt"),
      sortable: true,
      cell: (row) => (
        <a
          href={hrefOf(row)}
          className="font-medium text-text-primary tabular-nums underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
          onClick={(event) => {
            if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            onOpen(row);
          }}
        >
          {formatInstant(row.requestedAt)}
        </a>
      ),
    },
    { id: "student", header: t("payments.reversal.list.columns.student"), cell: (row) => row.studentCode ?? none },
    { id: "amount", header: t("payments.reversal.list.columns.amount"), sortable: true, align: "end", cell: (row) => <MoneyAmount value={row.amount} size="sm" emphasis="strong" /> },
    { id: "status", header: t("payments.reversal.list.columns.status"), cell: (row) => <ReversalStatusBadge status={row.status} /> },
  ];

  return (
    <section aria-labelledby="payment-reversals-heading" className="flex flex-col gap-3">
      <PageHeader title={t("payments.reversal.list.heading")} headingLevel={2} headingId="payment-reversals-heading" description={t("payments.reversal.list.description")} />
      <div role="group" aria-label={t("resource.filters")} className="flex flex-wrap items-end gap-x-3 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface px-3 py-2">
        <OptionField
          label={t("payments.reversal.list.filterStatus")}
          controlId="payment-reversals-status"
          value={filters.status.value}
          placeholder={t("resource.allOption")}
          options={REVERSAL_LIST_STATUSES.map((status) => ({ value: status, label: t(`payments.reversal.statuses.${status}`) }))}
          onChange={filters.status.onChange}
        />
      </div>
      <Table stickyHeader captionHidden {...table} caption={t("payments.reversal.list.caption")} columns={columns} rows={rows} getRowId={(row) => row.id} />
      <Pagination page={pagination.page} size={pagination.size} total={pagination.total} onPageChange={pagination.onPageChange} disabled={pagination.busy} />
    </section>
  );
}
