import { Alert, Button, EmptyState, ErrorState, MoneyAmount, Pagination, Skeleton, Table, type TableColumn } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { CreditRefund, CreditRefundPage } from "../charges-types.ts";
import { RefundStatusBadge } from "./RefundStatusBadge.tsx";

export type CreditRefundsState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  | { readonly kind: "empty" }
  /** `busy`: another page is being read, so the pagination waits. */
  | { readonly kind: "ready"; readonly page: CreditRefundPage; readonly busy: boolean };

export interface CreditRefundsViewProps {
  readonly state: CreditRefundsState;
  /** Whether the interface offers Approve and Reject on this request (it waits, the person holds `payments:approve`, and did not make it). The server decides again. */
  readonly canDecide: (refund: CreditRefund) => boolean;
  /** Whether the interface offers Cancel on this refund (it is approved and the person holds `payments:approve`). The server decides again. */
  readonly canCancel: (refund: CreditRefund) => boolean;
  /** Whether the interface offers "Mark as delivered" on this refund (it is approved and the person holds what its method needs). The server decides again. */
  readonly canDeliver: (refund: CreditRefund) => boolean;
  /** The success of the last write, already translated. It is told in a live region. */
  readonly notice?: string | undefined;
  /** Zero based, like the server. */
  readonly onPageChange: (page: number) => void;
  readonly onApprove: (refund: CreditRefund) => void;
  readonly onReject: (refund: CreditRefund) => void;
  readonly onCancel: (refund: CreditRefund) => void;
  readonly onDeliver: (refund: CreditRefund) => void;
  /** Reads the refunds again: the way forward of a student with none. */
  readonly onRefresh: () => void;
}

/**
 * The requests to give credit back that the student has, newest first, one page of the server's. Each row says when, for whom, how much, by which method and in
 * which state; a rejected one lists its reason, a cancelled one its reason and a delivered one the day and, for a transfer, the bank and the reference. The
 * figures are the server's and nothing here adds or rounds one; the paging and the order are the server's.
 */
export function CreditRefundsView({ state, canDecide, canCancel, canDeliver, notice, onPageChange, onApprove, onReject, onCancel, onDeliver, onRefresh }: CreditRefundsViewProps) {
  const { t } = useAdminText();
  const none = t("charges.refund.list.noValue");
  const columns: readonly TableColumn<CreditRefund>[] = [
    { id: "requestedAt", header: t("charges.refund.list.columns.requestedAt"), cell: (row) => formatInstant(row.requestedAt) },
    { id: "student", header: t("charges.refund.list.columns.student"), cell: (row) => row.studentCode ?? none },
    { id: "method", header: t("charges.refund.list.columns.method"), cell: (row) => t(`charges.refund.methods.${row.method}`) },
    { id: "amount", header: t("charges.refund.list.columns.amount"), align: "end", cell: (row) => <MoneyAmount value={row.amount} size="sm" emphasis="strong" /> },
    {
      id: "status",
      header: t("charges.refund.list.columns.status"),
      cell: (row) => (
        <div className="flex flex-col gap-1">
          <RefundStatusBadge status={row.status} />
          {row.status === "PENDING" ? <span className="text-xs text-text-secondary">{t("charges.refund.list.expires", { date: formatInstant(row.expiresAt) })}</span> : null}
        </div>
      ),
    },
    {
      id: "detail",
      header: t("charges.refund.list.columns.detail"),
      cell: (row) => (
        <div className="flex flex-col gap-1">
          <span className="whitespace-pre-wrap">{row.reason}</span>
          {row.decision?.kind === "REJECTED" && row.decision.reason != null ? (
            <span className="text-text-secondary">{t("charges.refund.list.rejectedBecause", { reason: row.decision.reason })}</span>
          ) : null}
          {row.cancellation === undefined ? null : <span className="text-text-secondary">{t("charges.refund.list.cancelledBecause", { reason: row.cancellation.reason })}</span>}
          {row.delivery === undefined ? null : (
            <>
              <span className="text-text-secondary">{t("charges.refund.list.deliveredOn", { date: formatInstant(row.delivery.deliveredAt) })}</span>
              {row.delivery.bankName == null || row.delivery.bankReference == null ? null : (
                <span className="text-text-secondary">{t("charges.refund.list.deliveredByTransfer", { bank: row.delivery.bankName, reference: row.delivery.bankReference })}</span>
              )}
            </>
          )}
        </div>
      ),
    },
    {
      id: "actions",
      header: t("charges.refund.list.columns.actions"),
      cell: (row) => {
        const names = { student: row.studentCode ?? none, date: formatInstant(row.requestedAt) };
        const decide = canDecide(row);
        const cancel = canCancel(row);
        const deliver = canDeliver(row);
        if (!decide && !cancel && !deliver) return null;
        return (
          <div className="flex flex-wrap gap-2">
            {decide ? (
              <>
                <Button
                  size="xs"
                  variant="success-soft"
                  aria-label={t("charges.refund.list.approveIn", names)}
                  onClick={() => {
                    onApprove(row);
                  }}
                >
                  {t("charges.refund.list.approve")}
                </Button>
                <Button
                  size="xs"
                  variant="destructive-soft"
                  aria-label={t("charges.refund.list.rejectIn", names)}
                  onClick={() => {
                    onReject(row);
                  }}
                >
                  {t("charges.refund.list.reject")}
                </Button>
              </>
            ) : null}
            {deliver ? (
              <Button
                size="xs"
                variant="success-soft"
                aria-label={t("charges.refund.list.deliverIn", names)}
                onClick={() => {
                  onDeliver(row);
                }}
              >
                {t("charges.refund.list.deliver")}
              </Button>
            ) : null}
            {cancel ? (
              <Button
                size="xs"
                variant="destructive-soft"
                aria-label={t("charges.refund.list.cancelIn", names)}
                onClick={() => {
                  onCancel(row);
                }}
              >
                {t("charges.refund.list.cancel")}
              </Button>
            ) : null}
          </div>
        );
      },
    },
  ];
  return (
    <section aria-labelledby="credit-refunds-heading" className="flex flex-col gap-3">
      <div>
        <h3 id="credit-refunds-heading" className="text-lg font-semibold">
          {t("charges.refund.list.heading")}
        </h3>
        <p className="text-sm text-text-secondary">{t("charges.refund.list.description")}</p>
      </div>
      <div role="status" aria-live="polite">
        {notice === undefined ? null : <Alert variant="info">{notice}</Alert>}
      </div>
      {state.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-2">
          <p role="status" className="sr-only">
            {t("charges.refund.list.loading")}
          </p>
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : state.kind === "error" ? (
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      ) : state.kind === "empty" ? (
        <EmptyState
          title={t("charges.refund.list.emptyTitle")}
          description={t("charges.refund.list.emptyDescription")}
          action={{ label: t("charges.credit.refresh"), onAction: onRefresh }}
        />
      ) : (
        <div className="flex flex-col gap-3" aria-busy={state.busy || undefined}>
          <Table
            caption={t("charges.refund.list.caption")}
            captionHidden
            density="compact"
            columns={columns}
            rows={state.page.items}
            getRowId={(row) => row.id}
            empty={{
              title: t("charges.refund.list.emptyTitle"),
              description: t("charges.refund.list.emptyDescription"),
              action: { label: t("charges.credit.refresh"), onAction: onRefresh },
            }}
          />
          <Pagination
            page={state.page.page}
            size={state.page.size}
            total={state.page.total}
            onPageChange={onPageChange}
            disabled={state.busy}
            label={t("charges.refund.list.pagination")}
          />
        </div>
      )}
    </section>
  );
}
