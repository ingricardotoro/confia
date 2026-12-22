import type { TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CaiRange } from "../invoicing-types.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { OptionField, type Option } from "../../../shared/resource-screen/components/fields.tsx";
import {
  ResourceScreen,
  type ListTableState,
  type ResourcePagination,
} from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { formatCount } from "../format-count.ts";
import { CAI_RANGE_STATUSES } from "../invoicing-search.ts";
import { CaiAlertBadge, CaiStatusBadge } from "./CaiBadges.tsx";
import { ConsumptionBar } from "./ConsumptionBar.tsx";

export interface CaiRangesViewProps {
  readonly rows: readonly CaiRange[];
  readonly table: ListTableState;
  readonly pagination: ResourcePagination;
  /** The one filter. An empty value means "all". */
  readonly filters: { readonly status: { readonly value: string; readonly onChange: (status: string) => void } };
  /** The address of a range, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (row: CaiRange) => string;
  readonly onOpen: (row: CaiRange) => void;
  /** Absent when the person cannot register: the action is not drawn. */
  readonly onCreate?: (() => void) | undefined;
  /** The address of the registration screen: the action is a link to it, and a plain click is `onCreate`. */
  readonly createHref?: string | undefined;
}

/**
 * The CAI ranges as a table: the CAI (a link to its detail), the document type, the codes of the establishment and the emission point, the
 * numbers, the status, the consumption bar with the percentage the server sent, the deadline with the days remaining, and the alert level
 * in text. Everything shown is what the server computed (as of today in Honduras): the browser sorts, filters and computes nothing.
 */
export function CaiRangesView({ rows, table, pagination, filters, hrefOf, onOpen, onCreate, createHref }: CaiRangesViewProps) {
  const { t } = useAdminText();
  const statusOptions: readonly Option[] = CAI_RANGE_STATUSES.map((status) => ({ value: status, label: t(`invoicing.caiRanges.statuses.${status}`) }));
  const columns: readonly TableColumn<CaiRange>[] = [
    {
      id: "cai",
      header: t("invoicing.caiRanges.columns.cai"),
      cell: (row) => (
        <a
          href={hrefOf(row)}
          className="font-identifier font-medium text-text-primary underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
          onClick={(event) => {
            if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            onOpen(row);
          }}
        >
          {row.cai}
        </a>
      ),
    },
    { id: "documentType", header: t("invoicing.caiRanges.columns.documentType"), cell: (row) => t(`invoicing.caiRanges.documentTypes.${row.documentType}`) },
    { id: "establishmentCode", header: t("invoicing.caiRanges.columns.establishment"), cell: (row) => <span className="font-identifier">{row.establishmentCode}</span> },
    { id: "emissionPointCode", header: t("invoicing.caiRanges.columns.emissionPoint"), cell: (row) => <span className="font-identifier">{row.emissionPointCode}</span> },
    {
      id: "range",
      header: t("invoicing.caiRanges.columns.range"),
      align: "end",
      cell: (row) => <span className="tabular-nums">{t("invoicing.caiRanges.rangeValue", { from: formatCount(row.rangeFrom), to: formatCount(row.rangeTo) })}</span>,
    },
    { id: "status", header: t("invoicing.caiRanges.columns.status"), cell: (row) => <CaiStatusBadge status={row.status} /> },
    { id: "consumption", header: t("invoicing.caiRanges.columns.consumption"), cell: (row) => <ConsumptionBar cai={row.cai} consumption={row.consumption} /> },
    { id: "authorizedOn", header: t("invoicing.caiRanges.columns.authorizedOn"), sortable: true, cell: (row) => formatIsoDate(row.authorizedOn) },
    { id: "issuanceDeadline", header: t("invoicing.caiRanges.columns.issuanceDeadline"), sortable: true, cell: (row) => formatIsoDate(row.issuanceDeadline) },
    {
      id: "daysRemaining",
      header: t("invoicing.caiRanges.columns.daysRemaining"),
      align: "end",
      cell: (row) => <span className="tabular-nums">{t("invoicing.caiRanges.daysValue", { count: row.consumption.daysRemaining })}</span>,
    },
    { id: "alert", header: t("invoicing.caiRanges.columns.alert"), cell: (row) => <CaiAlertBadge level={row.consumption.alertLevel} /> },
    { id: "createdAt", header: t("invoicing.caiRanges.columns.createdAt"), sortable: true, cell: (row) => formatInstant(row.createdAt) },
  ];

  return (
    <ResourceScreen
      heading={t("invoicing.caiRanges.heading")}
      description={t("invoicing.caiRanges.description")}
      createLabel={t("invoicing.caiRanges.create")}
      onCreate={onCreate}
      createHref={createHref}
      filters={
        <OptionField
          label={t("invoicing.caiRanges.filterStatus")}
          controlId="cai-ranges-filter-status"
          value={filters.status.value}
          options={statusOptions}
          placeholder={t("resource.allOption")}
          onChange={filters.status.onChange}
        />
      }
      table={{ ...table, caption: t("invoicing.caiRanges.caption"), columns, rows, getRowId: (row) => row.id }}
      pagination={pagination}
    />
  );
}
