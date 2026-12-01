import { Alert, MoneyAmount, PageHeader, Pagination, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { OptionField } from "../../../shared/resource-screen/components/fields.tsx";
import type { ListTableState, ResourceNotice, ResourcePagination } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { MANUAL_CHARGE_LIST_STATUSES } from "../charges-search.ts";
import type { ManualCharge } from "../charges-types.ts";
import { ManualChargeStatusBadge } from "./ManualChargeStatusBadge.tsx";

export interface ManualChargesViewProps {
  readonly filters: { readonly status: { readonly value: string; readonly onChange: (status: string) => void } };
  readonly rows: readonly ManualCharge[];
  readonly table: ListTableState;
  readonly pagination: ResourcePagination;
  /** The result of the last action, already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** The address of a request, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (row: ManualCharge) => string;
  readonly onOpen: (row: ManualCharge) => void;
}

/**
 * The inbox of manual charge requests as the server pages, filters and orders them: when each was requested, for which student (their code), the concept,
 * the month, the due date, the total as the server computed it and the state. A row opens its detail, where a pending request is decided.
 */
export function ManualChargesView({ filters, rows, table, pagination, notice, hrefOf, onOpen }: ManualChargesViewProps) {
  const { t } = useAdminText();
  const none = t("charges.manualCharge.list.noValue");
  const columns: readonly TableColumn<ManualCharge>[] = [
    {
      id: "requestedAt",
      header: t("charges.manualCharge.list.columns.requestedAt"),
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
    { id: "student", header: t("charges.manualCharge.list.columns.student"), cell: (row) => row.studentCode ?? none },
    { id: "concept", header: t("charges.manualCharge.list.columns.concept"), cell: (row) => row.conceptName ?? row.conceptCode ?? none },
    { id: "period", header: t("charges.manualCharge.list.columns.period"), cell: (row) => <span className="tabular-nums">{row.periodLabel}</span> },
    { id: "dueOn", header: t("charges.manualCharge.list.columns.dueOn"), sortable: true, cell: (row) => <span className="tabular-nums">{formatIsoDate(row.dueOn)}</span> },
    { id: "total", header: t("charges.manualCharge.list.columns.total"), sortable: true, align: "end", cell: (row) => <MoneyAmount value={row.total} size="sm" emphasis="strong" /> },
    { id: "status", header: t("charges.manualCharge.list.columns.status"), cell: (row) => <ManualChargeStatusBadge status={row.status} /> },
  ];

  return (
    <section aria-labelledby="manual-charges-heading" className="flex flex-col gap-3">
      <PageHeader
        title={t("charges.manualCharge.list.heading")}
        headingLevel={2}
        headingId="manual-charges-heading"
        description={t("charges.manualCharge.list.description")}
      />
      <div role="group" aria-label={t("resource.filters")} className="flex flex-wrap items-end gap-x-3 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface px-3 py-2">
        <OptionField
          label={t("charges.manualCharge.list.filterStatus")}
          controlId="manual-charges-status"
          value={filters.status.value}
          placeholder={t("resource.allOption")}
          options={MANUAL_CHARGE_LIST_STATUSES.map((status) => ({ value: status, label: t(`charges.manualCharge.statuses.${status}`) }))}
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
      <Table stickyHeader captionHidden {...table} caption={t("charges.manualCharge.list.caption")} columns={columns} rows={rows} getRowId={(row) => row.id} />
      <Pagination page={pagination.page} size={pagination.size} total={pagination.total} onPageChange={pagination.onPageChange} disabled={pagination.busy} />
    </section>
  );
}
