import { Alert, Breadcrumb, Badge, ErrorState, PageHeader, Pagination, Skeleton, Table, type TableColumn } from "@confia/ui";
import type { ReactNode } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ListTableState, ResourcePagination } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { leftoverOf } from "../continuity-model.ts";
import { formatCount } from "../format-count.ts";
import type { SequenceContinuityDetail, VoidedNumber } from "../reporting-types.ts";

export type SequenceContinuityDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a range that is not in this institution (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  | { readonly kind: "ready"; readonly detail: SequenceContinuityDetail };

export interface SequenceContinuityDetailViewProps {
  readonly state: SequenceContinuityDetailState;
  readonly backHref: string;
  readonly onBack: () => void;
  /** The server page of the voided numbers: the state of its table (order, empty) and its pages. */
  readonly voided: { readonly table: ListTableState; readonly pagination: ResourcePagination };
}

const DESTRUCTIVE = "border-(--alert-destructive-border) bg-(--alert-destructive-bg) text-(--alert-destructive-fg)";

function Item({ term, children }: { readonly term: string; readonly children: ReactNode }) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{term}</dt>
      <dd className="text-sm font-medium text-text-primary tabular-nums">{children}</dd>
    </div>
  );
}

interface Interval {
  readonly from: number;
  readonly to: number;
  readonly count: number;
}

/**
 * The continuity of one CAI range as the server counted it: the verdict in words (zero unjustified gaps is the calm state; a gap or a document past the counter is a
 * severe integrity defect, told with text and never by color alone), the figures, the runs of consumed numbers that have no document (with a notice when the server
 * truncated them) and the voided numbers, a server page, each with the approved decision that backs it: who decided, when and the code of the reason in words. The
 * text of a reason never reaches this screen. The note on top says the values are provisional, pending the accountant. The browser counts and compares nothing.
 */
export function SequenceContinuityDetailView({ state, backHref, onBack, voided }: SequenceContinuityDetailViewProps) {
  const { t } = useAdminText();
  const detail = state.kind === "ready" ? state.detail : undefined;
  const range = detail?.range;
  const title = range === undefined ? t("navigation.reportsSequenceContinuity") : t("reports.sequenceContinuity.detail.heading", { cai: range.cai });

  const intervalColumns: readonly TableColumn<Interval>[] = [
    { id: "from", header: t("reports.sequenceContinuity.detail.gapsFrom"), align: "end", cell: (row) => <span className="tabular-nums">{formatCount(row.from)}</span> },
    { id: "to", header: t("reports.sequenceContinuity.detail.gapsTo"), align: "end", cell: (row) => <span className="tabular-nums">{formatCount(row.to)}</span> },
    { id: "count", header: t("reports.sequenceContinuity.detail.gapsCount"), align: "end", cell: (row) => <span className="tabular-nums">{formatCount(row.count)}</span> },
  ];
  const voidedColumns: readonly TableColumn<VoidedNumber>[] = [
    {
      id: "sequenceNumber",
      header: t("reports.sequenceContinuity.detail.voidedColumns.sequenceNumber"),
      sortable: true,
      align: "end",
      cell: (row) => <span className="tabular-nums">{formatCount(row.sequenceNumber)}</span>,
    },
    { id: "documentNumber", header: t("reports.sequenceContinuity.detail.voidedColumns.documentNumber"), cell: (row) => <span className="font-identifier">{row.documentNumber}</span> },
    { id: "issuedAt", header: t("reports.sequenceContinuity.detail.voidedColumns.issuedAt"), cell: (row) => formatInstant(row.issuedAt) },
    {
      id: "justification",
      header: t("reports.sequenceContinuity.detail.voidedColumns.justification"),
      cell: (row) =>
        row.justified ? (
          <Badge variant="success" dot="filled">
            {t("reports.sequenceContinuity.detail.justified")}
          </Badge>
        ) : (
          <Badge variant="outline" dot="filled" className={DESTRUCTIVE}>
            {t("reports.sequenceContinuity.detail.unjustified")}
          </Badge>
        ),
    },
    {
      id: "decidedBy",
      header: t("invoicing.voids.fields.decidedBy"),
      cell: (row) => (row.decision === undefined ? t("invoicing.voids.list.noValue") : <span className="font-identifier break-all">{row.decision.decidedBy}</span>),
    },
    {
      id: "decidedAt",
      header: t("invoicing.voids.fields.decidedAt"),
      cell: (row) => (row.decision === undefined ? t("invoicing.voids.list.noValue") : formatInstant(row.decision.decidedAt)),
    },
    {
      id: "reason",
      header: t("invoicing.voids.fields.reason"),
      cell: (row) => (row.decision === undefined ? t("invoicing.voids.list.noValue") : t(`invoicing.voids.reasons.${row.decision.reasonCode}`)),
    },
  ];

  const back = <BackLink href={backHref} label={t("reports.sequenceContinuity.detail.back")} onBack={onBack} />;
  const breadcrumb =
    range === undefined ? (
      back
    ) : (
      <Breadcrumb
        label={t("shell.breadcrumbLabel")}
        items={[
          { id: "report", label: t("navigation.reportsSequenceContinuity"), href: backHref, onNavigate: onBack },
          { id: "range", label: range.cai },
        ]}
      />
    );

  return (
    <section aria-labelledby="sequence-continuity-range-heading" className="flex flex-col gap-3">
      <PageHeader title={title} headingLevel={2} headingId="sequence-continuity-range-heading" breadcrumb={breadcrumb} />
      {state.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-3">
          <p role="status" className="sr-only">
            {t("reports.sequenceContinuity.detail.loading")}
          </p>
          <Skeleton className="h-16 w-full" />
          <Skeleton className="h-40 w-full" />
          <Skeleton className="h-32 w-full" />
        </div>
      ) : state.kind === "error" ? (
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      ) : state.kind === "blocked" ? (
        <Alert variant="warning">
          <p className="font-medium">{state.title}</p>
          <p className="mt-1">{state.description}</p>
        </Alert>
      ) : (
        <>
          <Alert variant="info">
            <p>{t("reports.sequenceContinuity.provisional")}</p>
          </Alert>
          {state.detail.range.hasIntegrityDefect ? (
            <Alert variant="destructive" title={t("reports.sequenceContinuity.detail.verdictDefectTitle")}>
              <p>
                {t("reports.sequenceContinuity.detail.verdictDefectDescription", {
                  gaps: state.detail.range.unjustifiedGaps,
                  beyond: state.detail.range.documentsBeyondCounter,
                })}
              </p>
            </Alert>
          ) : (
            <Alert variant="info" title={t("reports.sequenceContinuity.detail.verdictOkTitle")}>
              <p>{t("reports.sequenceContinuity.detail.verdictOkDescription")}</p>
            </Alert>
          )}
          <FiguresAndTables detail={state.detail} intervalColumns={intervalColumns} voidedColumns={voidedColumns} voided={voided} />
        </>
      )}
    </section>
  );
}

function FiguresAndTables({
  detail,
  intervalColumns,
  voidedColumns,
  voided,
}: {
  readonly detail: SequenceContinuityDetail;
  readonly intervalColumns: readonly TableColumn<Interval>[];
  readonly voidedColumns: readonly TableColumn<VoidedNumber>[];
  readonly voided: SequenceContinuityDetailViewProps["voided"];
}) {
  const { t } = useAdminText();
  const { range } = detail;
  const leftover = leftoverOf(range);
  return (
    <>
      <h3 className="text-base font-semibold text-text-primary">{t("reports.sequenceContinuity.detail.figuresHeading")}</h3>
      <div role="group" aria-label={t("reports.sequenceContinuity.detail.figuresHeading")} className="rounded-lg border border-border-subtle bg-bg-surface p-4">
        <dl className="grid grid-cols-2 gap-x-6 gap-y-3 md:grid-cols-3 lg:grid-cols-4">
          <Item term={t("invoicing.caiRanges.detail.fields.cai")}>
            <span className="font-identifier break-all">{range.cai}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.documentType")}>{t(`invoicing.caiRanges.documentTypes.${range.documentType}`)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.establishment")}>{range.establishmentCode}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.emissionPoint")}>{range.emissionPointCode}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.range")}>
            {t("invoicing.caiRanges.rangeValue", { from: formatCount(range.rangeFrom), to: formatCount(range.rangeTo) })}
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.currentNumber")}>{formatCount(range.currentNumber)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.status")}>{t(`invoicing.caiRanges.statuses.${range.status}`)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.authorizedOn")}>{formatIsoDate(range.authorizedOn)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.issuanceDeadline")}>{formatIsoDate(range.issuanceDeadline)}</Item>
          <Item term={t("reports.sequenceContinuity.columns.issued")}>{formatCount(range.issued)}</Item>
          <Item term={t("reports.sequenceContinuity.columns.inForce")}>{formatCount(range.inForce)}</Item>
          <Item term={t("reports.sequenceContinuity.columns.voided")}>{formatCount(range.voided)}</Item>
          <Item term={t("reports.sequenceContinuity.columns.justifiedVoided")}>{formatCount(range.justifiedVoided)}</Item>
          <Item term={t("reports.sequenceContinuity.detail.fields.voidedWithoutDecision")}>{formatCount(range.voidedWithoutDecision)}</Item>
          <Item term={t("reports.sequenceContinuity.detail.fields.missingNumbers")}>{formatCount(range.missingNumbers)}</Item>
          <Item term={t("reports.sequenceContinuity.columns.gaps")}>{formatCount(range.unjustifiedGaps)}</Item>
          <Item term={t("reports.sequenceContinuity.detail.fields.documentsBeyondCounter")}>{formatCount(range.documentsBeyondCounter)}</Item>
          <Item term={t(leftover.kind === "available" ? "invoicing.caiRanges.detail.fields.remaining" : "reports.sequenceContinuity.detail.fields.unused")}>
            {formatCount(leftover.count)}
          </Item>
        </dl>
      </div>
      <h3 className="text-base font-semibold text-text-primary">{t("reports.sequenceContinuity.detail.gapsHeading")}</h3>
      {detail.gapIntervals.length === 0 ? (
        <p className="text-sm text-text-secondary">{t("reports.sequenceContinuity.detail.gapsEmpty")}</p>
      ) : (
        <>
          <Table
            captionHidden
            density="compact"
            caption={t("reports.sequenceContinuity.detail.gapsHeading")}
            columns={intervalColumns}
            rows={detail.gapIntervals}
            getRowId={(row) => `${String(row.from)}-${String(row.to)}`}
            empty={{ title: t("reports.sequenceContinuity.detail.gapsEmpty"), action: voided.table.empty.action }}
          />
          {detail.gapIntervalsTruncated ? (
            <Alert variant="warning">
              <p>{t("reports.sequenceContinuity.detail.gapsTruncated", { count: detail.gapIntervals.length })}</p>
            </Alert>
          ) : null}
        </>
      )}
      <h3 className="text-base font-semibold text-text-primary">{t("reports.sequenceContinuity.detail.voidedHeading")}</h3>
      <Table
        captionHidden
        {...voided.table}
        caption={t("reports.sequenceContinuity.detail.voidedHeading")}
        columns={voidedColumns}
        rows={detail.voidedNumbers.items}
        getRowId={(row) => row.documentId}
      />
      <Pagination page={voided.pagination.page} size={voided.pagination.size} total={voided.pagination.total} onPageChange={voided.pagination.onPageChange} disabled={voided.pagination.busy} />
    </>
  );
}
