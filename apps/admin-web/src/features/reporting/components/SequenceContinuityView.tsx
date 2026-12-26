import { Badge, PageHeader, Alert, Pagination, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { OptionField, type Option } from "../../../shared/resource-screen/components/fields.tsx";
import type { ListTableState, ResourcePagination } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { leftoverOf } from "../continuity-model.ts";
import { formatCount } from "../format-count.ts";
import { CONTINUITY_DOCUMENT_TYPES, CONTINUITY_RANGE_STATUSES } from "../reporting-search.ts";
import type { RangeContinuity } from "../reporting-types.ts";

export interface SequenceContinuityViewProps {
  /** The two filters. An empty value means "all". */
  readonly filters: {
    readonly documentType: { readonly value: string; readonly onChange: (documentType: string) => void };
    readonly status: { readonly value: string; readonly onChange: (status: string) => void };
  };
  readonly rows: readonly RangeContinuity[];
  readonly table: ListTableState;
  readonly pagination: ResourcePagination;
  /** The address of a range, so a link opens in a new tab and a plain click is a navigation of the router. */
  readonly hrefOf: (row: RangeContinuity) => string;
  readonly onOpen: (row: RangeContinuity) => void;
}

const DESTRUCTIVE = "border-(--alert-destructive-border) bg-(--alert-destructive-bg) text-(--alert-destructive-fg)";

/**
 * The unjustified gaps of a range in words, with a dot as a second carrier. Zero is the expected, calm state; anything above zero is a severe integrity defect
 * and says so in text (never by color alone). The count is the server's.
 */
function GapsBadge({ count }: { readonly count: number }) {
  const { t } = useAdminText();
  return count > 0 ? (
    <Badge variant="outline" dot="filled" className={DESTRUCTIVE}>
      {t("reports.sequenceContinuity.gaps.some", { count })}
    </Badge>
  ) : (
    <Badge variant="neutral" dot="hollow">
      {t("reports.sequenceContinuity.gaps.none")}
    </Badge>
  );
}

/** Whether the range has an integrity defect, as the server flags it (an unjustified gap, or a document past the counter). */
function IntegrityBadge({ defect }: { readonly defect: boolean }) {
  const { t } = useAdminText();
  return defect ? (
    <Badge variant="outline" dot="filled" className={DESTRUCTIVE}>
      {t("reports.sequenceContinuity.integrity.defect")}
    </Badge>
  ) : (
    <Badge variant="neutral" dot="hollow">
      {t("reports.sequenceContinuity.integrity.ok")}
    </Badge>
  );
}

const count = (value: number) => <span className="tabular-nums">{formatCount(value)}</span>;

/**
 * The continuity of the fiscal correlatives as a table, one row per CAI range: the CAI (a link to its detail), where it numbers, the authorized range, the last
 * number used, the documents issued, in force and voided, the voided numbers that an approved decision backs, the unjustified gaps (highlighted when they exist; zero is
 * the expected state), the numbers not consumed (named «disponibles» in an open range and «no utilizados» in a closed one) and the integrity flag. Everything shown
 * is what the server counted (provisional, pending the accountant): the browser sorts, filters and computes nothing, and the note on top says so.
 */
export function SequenceContinuityView({ filters, rows, table, pagination, hrefOf, onOpen }: SequenceContinuityViewProps) {
  const { t } = useAdminText();
  const typeOptions: readonly Option[] = CONTINUITY_DOCUMENT_TYPES.map((type) => ({ value: type, label: t(`invoicing.caiRanges.documentTypes.${type}`) }));
  const statusOptions: readonly Option[] = CONTINUITY_RANGE_STATUSES.map((status) => ({ value: status, label: t(`invoicing.caiRanges.statuses.${status}`) }));
  const columns: readonly TableColumn<RangeContinuity>[] = [
    {
      id: "cai",
      header: t("invoicing.caiRanges.columns.cai"),
      cell: (row) => (
        <a
          href={hrefOf(row)}
          aria-label={t("reports.sequenceContinuity.open", { cai: row.cai })}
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
    {
      id: "establishmentCode",
      header: t("invoicing.caiRanges.columns.establishment"),
      sortable: true,
      cell: (row) => <span className="font-identifier">{row.establishmentCode}</span>,
    },
    { id: "emissionPointCode", header: t("invoicing.caiRanges.columns.emissionPoint"), cell: (row) => <span className="font-identifier">{row.emissionPointCode}</span> },
    {
      id: "rangeFrom",
      header: t("invoicing.caiRanges.columns.range"),
      sortable: true,
      align: "end",
      cell: (row) => <span className="tabular-nums">{t("invoicing.caiRanges.rangeValue", { from: formatCount(row.rangeFrom), to: formatCount(row.rangeTo) })}</span>,
    },
    {
      id: "status",
      header: t("invoicing.caiRanges.columns.status"),
      cell: (row) => (
        <Badge variant="neutral" dot={row.status === "active" ? "filled" : "hollow"}>
          {t(`invoicing.caiRanges.statuses.${row.status}`)}
        </Badge>
      ),
    },
    { id: "currentNumber", header: t("invoicing.caiRanges.detail.fields.currentNumber"), align: "end", cell: (row) => count(row.currentNumber) },
    { id: "issued", header: t("reports.sequenceContinuity.columns.issued"), align: "end", cell: (row) => count(row.issued) },
    { id: "inForce", header: t("reports.sequenceContinuity.columns.inForce"), align: "end", cell: (row) => count(row.inForce) },
    { id: "voided", header: t("reports.sequenceContinuity.columns.voided"), align: "end", cell: (row) => count(row.voided) },
    { id: "justifiedVoided", header: t("reports.sequenceContinuity.columns.justifiedVoided"), align: "end", cell: (row) => count(row.justifiedVoided) },
    { id: "gaps", header: t("reports.sequenceContinuity.columns.gaps"), cell: (row) => <GapsBadge count={row.unjustifiedGaps} /> },
    {
      id: "leftover",
      header: t("reports.sequenceContinuity.columns.leftover"),
      align: "end",
      cell: (row) => {
        const leftover = leftoverOf(row);
        return <span className="tabular-nums">{t(`reports.sequenceContinuity.leftover.${leftover.kind}`, { count: leftover.count })}</span>;
      },
    },
    { id: "integrity", header: t("reports.sequenceContinuity.columns.integrity"), cell: (row) => <IntegrityBadge defect={row.hasIntegrityDefect} /> },
  ];

  return (
    <section aria-labelledby="sequence-continuity-heading" className="flex flex-col gap-3">
      <PageHeader
        title={t("navigation.reportsSequenceContinuity")}
        headingLevel={2}
        headingId="sequence-continuity-heading"
        description={t("reports.sequenceContinuity.description")}
      />
      <Alert variant="info">
        <p>{t("reports.sequenceContinuity.provisional")}</p>
      </Alert>
      <div role="group" aria-label={t("resource.filters")} className="flex flex-wrap items-end gap-x-3 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface px-3 py-2">
        <OptionField
          label={t("invoicing.caiRanges.columns.documentType")}
          controlId="sequence-continuity-document-type"
          value={filters.documentType.value}
          placeholder={t("resource.allOption")}
          options={typeOptions}
          onChange={filters.documentType.onChange}
        />
        <OptionField
          label={t("invoicing.caiRanges.filterStatus")}
          controlId="sequence-continuity-status"
          value={filters.status.value}
          placeholder={t("resource.allOption")}
          options={statusOptions}
          onChange={filters.status.onChange}
        />
      </div>
      <Table stickyHeader captionHidden {...table} caption={t("reports.sequenceContinuity.caption")} columns={columns} rows={rows} getRowId={(row) => row.id} />
      <Pagination page={pagination.page} size={pagination.size} total={pagination.total} onPageChange={pagination.onPageChange} disabled={pagination.busy} />
    </section>
  );
}
