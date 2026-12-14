import { EmptyState, ErrorState, MoneyAmount, Pagination, Skeleton, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { CreditApplication, CreditApplicationPage } from "../charges-types.ts";

export type CreditHistoryState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  | { readonly kind: "empty" }
  /** `busy`: another page is being read, so the pagination waits. */
  | { readonly kind: "ready"; readonly page: CreditApplicationPage; readonly busy: boolean };

export interface CreditHistoryViewProps {
  readonly state: CreditHistoryState;
  /** Zero based, like the server. */
  readonly onPageChange: (page: number) => void;
  /** Reads the history again: the way forward of a student with no applications. */
  readonly onRefresh: () => void;
}

/**
 * The applications of credit of a student, newest first, one page of the server's. Each row says when, how much and which charges received it. The figures
 * are the server's and nothing here adds or rounds one; the paging is the server's and so is the order.
 */
export function CreditHistoryView({ state, onPageChange, onRefresh }: CreditHistoryViewProps) {
  const { t } = useAdminText();
  const columns: readonly TableColumn<CreditApplication>[] = [
    { id: "appliedAt", header: t("charges.credit.history.columns.appliedAt"), cell: (row) => formatInstant(row.appliedAt) },
    { id: "amount", header: t("charges.credit.history.columns.amount"), align: "end", cell: (row) => <MoneyAmount value={row.amount} size="sm" emphasis="strong" /> },
    {
      id: "lines",
      header: t("charges.credit.history.columns.lines"),
      cell: (row) => (
        <ul className="flex flex-col gap-1">
          {row.lines.map((line) => (
            <li key={`${line.paymentId}:${line.chargeId}`} className="flex flex-wrap items-baseline justify-between gap-x-3">
              <span>
                {t("charges.credit.history.line", {
                  concept: line.conceptName ?? line.conceptCode ?? t("charges.credit.noConcept"),
                  period: line.periodLabel ?? t("charges.credit.noValue"),
                })}
              </span>
              <MoneyAmount value={line.amount} size="sm" />
            </li>
          ))}
        </ul>
      ),
    },
  ];
  return (
    <section aria-labelledby="credit-history-heading" className="flex flex-col gap-3">
      <h3 id="credit-history-heading" className="text-lg font-semibold">
        {t("charges.credit.history.heading")}
      </h3>
      {state.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-2">
          <p role="status" className="sr-only">
            {t("charges.credit.history.loading")}
          </p>
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : state.kind === "error" ? (
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      ) : state.kind === "empty" ? (
        <EmptyState
          title={t("charges.credit.history.emptyTitle")}
          description={t("charges.credit.history.emptyDescription")}
          action={{ label: t("charges.credit.refresh"), onAction: onRefresh }}
        />
      ) : (
        <div className="flex flex-col gap-3" aria-busy={state.busy || undefined}>
          <Table
            caption={t("charges.credit.history.caption")}
            captionHidden
            density="compact"
            columns={columns}
            rows={state.page.items}
            getRowId={(row) => row.id}
            empty={{
              title: t("charges.credit.history.emptyTitle"),
              description: t("charges.credit.history.emptyDescription"),
              action: { label: t("charges.credit.refresh"), onAction: onRefresh },
            }}
          />
          <Pagination
            page={state.page.page}
            size={state.page.size}
            total={state.page.total}
            onPageChange={onPageChange}
            disabled={state.busy}
            label={t("charges.credit.history.pagination")}
          />
        </div>
      )}
    </section>
  );
}
