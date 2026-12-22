import { Alert, Breadcrumb, Button, ErrorState, PageHeader, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import type { Payment } from "../payments-types.ts";
import { AllocationsTable } from "./AllocationsTable.tsx";
import { PaymentStatusBadge } from "./PaymentStatusBadge.tsx";
import { PaymentSummary } from "./PaymentSummary.tsx";
import { ReversalInForcePanel } from "./ReversalInForcePanel.tsx";

export type PaymentDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a payment that is not in this institution or not the person (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  | { readonly kind: "ready"; readonly payment: Payment };

/**
 * What the page says of the invoice of a confirmed payment. Absent when the payment is not confirmed or the person may not read invoices. While the container
 * checks (the invoice of the payment, then the emission points) it is `checking` and nothing is offered, so no one issues a second invoice by guessing; a
 * lookup that failed is told with a retry; a payment with no active range of invoices says so and offers nothing; otherwise the person may issue the invoice
 * or, when one exists, open it.
 */
export type PaymentInvoiceState =
  | { readonly kind: "checking" }
  | { readonly kind: "lookup-failed"; readonly onRetry: () => void }
  | { readonly kind: "ranges-failed"; readonly onRetry: () => void }
  | { readonly kind: "no-range" }
  | { readonly kind: "issue"; readonly onIssue: () => void }
  | { readonly kind: "view"; readonly number: string; readonly onView: () => void };

export interface PaymentDetailViewProps {
  readonly state: PaymentDetailState;
  readonly backHref: string;
  readonly onBack: () => void;
  /** The result of the last action of the person (a confirmation or a rejection), already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** Present when the payment is a declared transfer: the actions that open the decision dialogs. The server decides who may decide. */
  readonly onConfirm?: (() => void) | undefined;
  readonly onReject?: (() => void) | undefined;
  /** Present when the payment is confirmed, has no request in force and the person holds `payments:void`: opens the request of its reversal. The server decides again. */
  readonly onRequestReversal?: (() => void) | undefined;
  /** Present when the payment has a request in force: opens it, where another person decides it. */
  readonly onViewReversal?: ((requestId: string) => void) | undefined;
  readonly onViewStatement: (studentId: string) => void;
  /** The invoice of a confirmed payment: the action to issue it or to open it, or what stands in the way. Absent when it does not apply. */
  readonly invoice?: PaymentInvoiceState | undefined;
}

/** What stands in the way of the invoice, in the page: the check in progress, a failed read with its retry, or no range to number it. */
function InvoiceNotice({ invoice }: { readonly invoice: PaymentInvoiceState | undefined }) {
  const { t } = useAdminText();
  switch (invoice?.kind) {
    case "checking":
      return (
        <div aria-busy="true" className="flex flex-col gap-1">
          <p role="status" className="sr-only">
            {t("payments.invoice.checking")}
          </p>
          <Skeleton className="h-8 w-56" />
        </div>
      );
    case "lookup-failed":
    case "ranges-failed": {
      const key = invoice.kind === "lookup-failed" ? "lookupFailed" : "rangesFailed";
      return (
        <Alert variant="warning">
          <p className="font-medium">{t(`payments.invoice.${key}Title`)}</p>
          <p className="mt-1">{t(`payments.invoice.${key}Description`)}</p>
          <Button variant="secondary" size="sm" className="mt-2" onClick={invoice.onRetry}>
            {t("payments.invoice.retry")}
          </Button>
        </Alert>
      );
    }
    case "no-range":
      return (
        <Alert variant="info">
          <p className="font-medium">{t("payments.invoice.noRangeTitle")}</p>
          <p className="mt-1">{t("payments.invoice.noRangeDescription")}</p>
        </Alert>
      );
    default:
      return null;
  }
}

/**
 * One payment with its allocations and its decision. A declared transfer offers Confirm and Reject, and says that it has changed nothing yet;
 * the interface cannot know who may decide, so the actions are offered and the server answers (it refuses the person who registered it and
 * anyone without the permission). A confirmed payment offers the request of its reversal to whoever may void, and says what the request in force waits for; a
 * reversed payment is shown struck through with its label and is never hidden. Every amount is the server own, shown as it arrived.
 */
export function PaymentDetailView({ state, backHref, onBack, notice, onConfirm, onReject, onRequestReversal, onViewReversal, onViewStatement, invoice }: PaymentDetailViewProps) {
  const { t } = useAdminText();
  const payment = state.kind === "ready" ? state.payment : undefined;
  const title = payment === undefined ? t("payments.list.heading") : t("payments.detail.heading", { date: formatIsoDate(payment.receivedOn) });
  const rejected = payment?.decision?.kind === "rejected";

  return (
    <section aria-labelledby="payment-heading" className="flex flex-col gap-3">
      <PageHeader
        title={title}
        headingLevel={2}
        headingId="payment-heading"
        {...(payment === undefined ? {} : { status: <PaymentStatusBadge status={payment.status} size="md" /> })}
        breadcrumb={
          payment === undefined ? (
            <BackLink href={backHref} label={t("payments.detail.back")} onBack={onBack} />
          ) : (
            <Breadcrumb
              label={t("shell.breadcrumbLabel")}
              items={[
                { id: "payments", label: t("payments.list.heading"), href: backHref, onNavigate: onBack },
                { id: "payment", label: title },
              ]}
            />
          )
        }
        {...(payment === undefined
          ? {}
          : {
              actions: (
                <div className="flex flex-wrap items-center gap-2">
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => {
                      onViewStatement(payment.studentId);
                    }}
                  >
                    {t("payments.detail.viewStatement")}
                  </Button>
                  {invoice?.kind === "view" ? (
                    <Button variant="secondary" size="sm" aria-label={t("payments.invoice.viewFor", { number: invoice.number })} onClick={invoice.onView}>
                      {t("payments.invoice.view")}
                    </Button>
                  ) : null}
                  {invoice?.kind === "issue" ? (
                    <Button variant="primary" size="sm" onClick={invoice.onIssue}>
                      {t("payments.invoice.issue")}
                    </Button>
                  ) : null}
                  {onRequestReversal === undefined ? null : (
                    <Button variant="destructive-soft" size="sm" onClick={onRequestReversal}>
                      {t("payments.detail.requestReversal")}
                    </Button>
                  )}
                  {onReject === undefined ? null : (
                    <Button variant="destructive-soft" size="sm" onClick={onReject}>
                      {t("payments.detail.reject")}
                    </Button>
                  )}
                  {onConfirm === undefined ? null : (
                    <Button variant="success" size="sm" onClick={onConfirm}>
                      {t("payments.detail.confirm")}
                    </Button>
                  )}
                </div>
              ),
            })}
      />
      <div aria-live="polite" aria-atomic="true" className="empty:hidden">
        {notice === undefined ? null : (
          <Alert variant={notice.tone === "error" ? "destructive" : "info"}>
            <p>{notice.message}</p>
            {notice.traceId === undefined ? null : <p className="mt-1">{t("resource.trace", { traceId: notice.traceId })}</p>}
          </Alert>
        )}
      </div>
      {state.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-3">
          <p role="status" className="sr-only">
            {t("payments.detail.loading")}
          </p>
          <Skeleton className="h-24 w-full" />
          <Skeleton className="h-40 w-full" />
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
          {state.payment.status === "declared" ? (
            <Alert variant="warning">
              <p>{t("payments.detail.declaredNote")}</p>
            </Alert>
          ) : null}
          {rejected ? (
            <Alert variant="info">
              <p>{t("payments.detail.rejectedNote")}</p>
            </Alert>
          ) : null}
          {state.payment.status === "reversed" ? (
            <Alert variant="info">
              <p>{t("payments.detail.reversedNote")}</p>
            </Alert>
          ) : null}
          {state.payment.reversal?.status === "PENDING" ? (
            <Alert variant="warning">
              <p>{t("payments.detail.reversalPendingNote", { date: formatInstant(state.payment.reversal.expiresAt) })}</p>
            </Alert>
          ) : null}
          <InvoiceNotice invoice={invoice} />
          <h3 className="text-base font-semibold text-text-primary">{t("payments.detail.summaryHeading")}</h3>
          <PaymentSummary payment={state.payment} />
          {state.payment.reversal === undefined ? null : (
            <ReversalInForcePanel
              reversal={state.payment.reversal}
              {...(onViewReversal === undefined
                ? {}
                : {
                    onView: () => {
                      onViewReversal(state.payment.reversal?.id ?? "");
                    },
                  })}
            />
          )}
          {state.payment.status === "confirmed" || state.payment.status === "reversed" ? (
            <>
              <h3 className="text-base font-semibold text-text-primary">{t("payments.detail.allocationsHeading")}</h3>
              {state.payment.status === "reversed" ? <p className="text-sm text-text-secondary">{t("payments.detail.reversedAllocationsNote")}</p> : null}
              <AllocationsTable
                allocations={state.payment.allocations}
                emptyAction={{
                  label: t("payments.detail.viewStatement"),
                  onAction: () => {
                    onViewStatement(state.payment.studentId);
                  },
                }}
              />
            </>
          ) : null}
        </>
      )}
    </section>
  );
}
