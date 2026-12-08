import { Alert, MoneyAmount, PageHeader, Pagination, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { OptionField } from "../../../shared/resource-screen/components/fields.tsx";
import type { ListTableState, ResourceNotice, ResourcePagination } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { ADJUSTMENT_LIST_STATUSES } from "../charges-search.ts";
import type { Adjustment } from "../charges-types.ts";
import { AdjustmentStatusBadge } from "./AdjustmentStatusBadge.tsx";

export interface AdjustmentsViewProps {
  readonly filters: { readonly status: { readonly value: string; readonly onChange: (status: string) => void } };
  readonly rows: readonly Adjustment[];
  readonly table: ListTableState;
  readonly pagination: ResourcePagination;
  /** The result of the last action, already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** The address of a request, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (row: Adjustment) => string;
  readonly onOpen: (row: Adjustment) => void;
}

/**
 * The inbox of adjustment requests as the server pages, filters and orders them: when each was requested, for which student (their code), the concept and
 * the month of the charge, the amount the server holds and the state. A row opens its detail, where a pending request is decided. Nothing here adds,
 * compares or rounds an amount.
 */
export function AdjustmentsView({ filters, rows, table, pagination, notice, hrefOf, onOpen }: AdjustmentsViewProps) {
  const { t } = useAdminText();
  const none = t("charges.adjustment.list.noValue");
  const columns: readonly TableColumn<Adjustment>[] = [
    {
      id: "requestedAt",
      header: t("charges.adjustment.list.columns.requestedAt"),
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
    { id: "student", header: t("charges.adjustment.list.columns.student"), cell: (row) => row.studentCode ?? none },
    { id: "concept", header: t("charges.adjustment.list.columns.concept"), cell: (row) => row.conceptName ?? row.conceptCode ?? none },
    { id: "period", header: t("charges.adjustment.list.columns.period"), cell: (row) => <span className="tabular-nums">{row.periodLabel ?? none}</span> },
    { id: "amount", header: t("charges.adjustment.list.columns.amount"), sortable: true, align: "end", cell: (row) => <MoneyAmount value={row.amount} size="sm" emphasis="strong" /> },
    { id: "status", header: t("charges.adjustment.list.columns.status"), cell: (row) => <AdjustmentStatusBadge status={row.status} /> },
  ];

  return (
    <section aria-labelledby="adjustments-heading" className="flex flex-col gap-3">
      <PageHeader title={t("charges.adjustment.list.heading")} headingLevel={2} headingId="adjustments-heading" description={t("charges.adjustment.list.description")} />
      <div role="group" aria-label={t("resource.filters")} className="flex flex-wrap items-end gap-x-3 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface px-3 py-2">
        <OptionField
          label={t("charges.adjustment.list.filterStatus")}
          controlId="adjustments-status"
          value={filters.status.value}
          placeholder={t("resource.allOption")}
          options={ADJUSTMENT_LIST_STATUSES.map((status) => ({ value: status, label: t(`charges.adjustment.statuses.${status}`) }))}
          onChange={filters.status.onChange}
        />
      </div>
      <div aria-live="polite" aria-atomic="true" className="empty:hidden">
        {notice === undefined ? null : (
          <Alert variant={notice.tone === "error" ? "destructive" : "info"}>
            <p>{notice.message}</p>
            {notice.traceId === undefined ? null : <p className="mt-1">{t("resource.trace", { traceId: notice.traceId })}</p>}
          </Alert>
        )}
      </div>
      <Table stickyHeader captionHidden {...table} caption={t("charges.adjustment.list.caption")} columns={columns} rows={rows} getRowId={(row) => row.id} />
      <Pagination page={pagination.page} size={pagination.size} total={pagination.total} onPageChange={pagination.onPageChange} disabled={pagination.busy} />
    </section>
  );
}
