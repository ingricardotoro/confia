import { Alert, Button, EmptyState, ErrorState, MoneyAmount, Pagination, Skeleton, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { CreditTransfer, CreditTransferPage } from "../charges-types.ts";
import { TransferStatusBadge } from "./TransferStatusBadge.tsx";

export type CreditTransfersState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  | { readonly kind: "empty" }
  /** `busy`: another page is being read, so the pagination waits. */
  | { readonly kind: "ready"; readonly page: CreditTransferPage; readonly busy: boolean };

export interface CreditTransfersViewProps {
  readonly state: CreditTransfersState;
  /** Whether the interface offers Approve and Reject on this request (it waits, the person holds `payments:approve`, and did not make it). The server decides again. */
  readonly canDecide: (request: CreditTransfer) => boolean;
  /** The success of the last decision or request, already translated. It is told in a live region. */
  readonly notice?: string | undefined;
  /** Zero based, like the server. */
  readonly onPageChange: (page: number) => void;
  readonly onApprove: (request: CreditTransfer) => void;
  readonly onReject: (request: CreditTransfer) => void;
  /** Reads the requests again: the way forward of a student with none. */
  readonly onRefresh: () => void;
}

/**
 * The requests to transfer credit that the student gives or receives, newest first, one page of the server's. Each row says when, between whom, how much and
 * in which state; an approved one lists the charges it paid and a rejected one its reason. The figures are the server's and nothing here adds or rounds one;
 * the paging and the order are the server's.
 */
export function CreditTransfersView({ state, canDecide, notice, onPageChange, onApprove, onReject, onRefresh }: CreditTransfersViewProps) {
  const { t } = useAdminText();
  const none = t("charges.transfer.list.noValue");
  const columns: readonly TableColumn<CreditTransfer>[] = [
    { id: "requestedAt", header: t("charges.transfer.list.columns.requestedAt"), cell: (row) => formatInstant(row.requestedAt) },
    { id: "transfer", header: t("charges.transfer.list.columns.transfer"), cell: (row) => t("charges.transfer.list.pair", { from: row.fromStudentCode ?? none, to: row.toStudentCode ?? none }) },
    { id: "amount", header: t("charges.transfer.list.columns.amount"), align: "end", cell: (row) => <MoneyAmount value={row.amount} size="sm" emphasis="strong" /> },
    {
      id: "status",
      header: t("charges.transfer.list.columns.status"),
      cell: (row) => (
        <div className="flex flex-col gap-1">
          <TransferStatusBadge status={row.status} />
          {row.status === "PENDING" ? <span className="text-xs text-text-secondary">{t("charges.transfer.list.expires", { date: formatInstant(row.expiresAt) })}</span> : null}
        </div>
      ),
    },
    {
      id: "detail",
      header: t("charges.transfer.list.columns.detail"),
      cell: (row) => (
        <div className="flex flex-col gap-1">
          <span className="whitespace-pre-wrap">{row.reason}</span>
          {row.decision?.kind === "REJECTED" && row.decision.reason != null ? (
            <span className="text-text-secondary">{t("charges.transfer.list.rejectedBecause", { reason: row.decision.reason })}</span>
          ) : null}
          {row.lines.length === 0 ? null : (
            <ul className="flex flex-col gap-1">
              {row.lines.map((line) => (
                <li key={`${line.paymentId}:${line.chargeId}`} className="flex flex-wrap items-baseline justify-between gap-x-3">
                  <span>{t("charges.transfer.list.line", { concept: line.conceptName ?? line.conceptCode ?? none, period: line.periodLabel ?? none })}</span>
                  <MoneyAmount value={line.amount} size="sm" />
                </li>
              ))}
            </ul>
          )}
        </div>
      ),
    },
    {
      id: "actions",
      header: t("charges.transfer.list.columns.actions"),
      cell: (row) =>
        canDecide(row) ? (
          <div className="flex flex-wrap gap-2">
            <Button
              size="xs"
              variant="success-soft"
              aria-label={t("charges.transfer.list.approveIn", { from: row.fromStudentCode ?? none, to: row.toStudentCode ?? none })}
              onClick={() => {
                onApprove(row);
              }}
            >
              {t("charges.transfer.list.approve")}
            </Button>
            <Button
              size="xs"
              variant="destructive-soft"
              aria-label={t("charges.transfer.list.rejectIn", { from: row.fromStudentCode ?? none, to: row.toStudentCode ?? none })}
              onClick={() => {
                onReject(row);
              }}
            >
              {t("charges.transfer.list.reject")}
            </Button>
          </div>
        ) : null,
    },
  ];
  return (
    <section aria-labelledby="credit-transfers-heading" className="flex flex-col gap-3">
      <div>
        <h3 id="credit-transfers-heading" className="text-lg font-semibold">
          {t("charges.transfer.list.heading")}
        </h3>
        <p className="text-sm text-text-secondary">{t("charges.transfer.list.description")}</p>
      </div>
      <div role="status" aria-live="polite">
        {notice === undefined ? null : <Alert variant="info">{notice}</Alert>}
      </div>
      {state.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-2">
          <p role="status" className="sr-only">
            {t("charges.transfer.list.loading")}
          </p>
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : state.kind === "error" ? (
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      ) : state.kind === "empty" ? (
        <EmptyState
          title={t("charges.transfer.list.emptyTitle")}
          description={t("charges.transfer.list.emptyDescription")}
          action={{ label: t("charges.credit.refresh"), onAction: onRefresh }}
        />
      ) : (
        <div className="flex flex-col gap-3" aria-busy={state.busy || undefined}>
          <Table
            caption={t("charges.transfer.list.caption")}
            captionHidden
            density="compact"
            columns={columns}
            rows={state.page.items}
            getRowId={(row) => row.id}
            empty={{
              title: t("charges.transfer.list.emptyTitle"),
              description: t("charges.transfer.list.emptyDescription"),
              action: { label: t("charges.credit.refresh"), onAction: onRefresh },
            }}
          />
          <Pagination
            page={state.page.page}
            size={state.page.size}
            total={state.page.total}
            onPageChange={onPageChange}
            disabled={state.busy}
            label={t("charges.transfer.list.pagination")}
          />
        </div>
      )}
    </section>
  );
}
