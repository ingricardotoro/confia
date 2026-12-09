import { Alert, Breadcrumb, Button, ErrorState, MoneyAmount, PageHeader, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import type { PaymentReversal } from "../payments-types.ts";
import { ReversalStatusBadge } from "./ReversalStatusBadge.tsx";

export type PaymentReversalDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a request that is not in this institution (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  /** `requester` says who asked, already worded; `isRequester` is whether the person looking is that account. */
  | { readonly kind: "ready"; readonly request: PaymentReversal; readonly requester: string; readonly isRequester: boolean };

export interface PaymentReversalDetailViewProps {
  readonly state: PaymentReversalDetailState;
  readonly backHref: string;
  readonly onBack: () => void;
  /** The result of the last action of the person (an approval or a rejection), already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** Present when the request is pending, the person may decide it and did not make it: the actions that open the decision dialogs. The server decides who may decide. */
  readonly onApprove?: (() => void) | undefined;
  readonly onReject?: (() => void) | undefined;
  readonly onViewPayment: (paymentId: string) => void;
}

/**
 * One reversal request with its decision. A pending request offers Approve and Reject when it is given the actions (the person holds `payments:approve`
 * and is not the requester), and says it changes nothing yet; an approved one says the payment is reversed. The amount is the one the server holds:
 * nothing here adds, subtracts or rounds one. The dates are the server's own, shown as they arrived.
 */
export function PaymentReversalDetailView({ state, backHref, onBack, notice, onApprove, onReject, onViewPayment }: PaymentReversalDetailViewProps) {
  const { t } = useAdminText();
  const request = state.kind === "ready" ? state.request : undefined;
  const title =
    request === undefined
      ? t("payments.reversal.list.heading")
      : request.studentCode == null
        ? t("payments.reversal.detail.headingNoStudent")
        : t("payments.reversal.detail.heading", { student: request.studentCode });
  const none = t("payments.reversal.detail.noValue");

  return (
    <section aria-labelledby="payment-reversal-heading" className="flex flex-col gap-3">
      <PageHeader
        title={title}
        headingLevel={2}
        headingId="payment-reversal-heading"
        {...(request === undefined ? {} : { status: <ReversalStatusBadge status={request.status} size="md" /> })}
        breadcrumb={
          request === undefined ? (
            <BackLink href={backHref} label={t("payments.reversal.detail.back")} onBack={onBack} />
          ) : (
            <Breadcrumb
              label={t("shell.breadcrumbLabel")}
              items={[
                { id: "requests", label: t("payments.reversal.list.heading"), href: backHref, onNavigate: onBack },
                { id: "request", label: title },
              ]}
            />
          )
        }
        {...(request === undefined
          ? {}
          : {
              actions: (
                <div className="flex flex-wrap items-center gap-2">
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => {
                      onViewPayment(request.paymentId);
                    }}
                  >
                    {t("payments.reversal.detail.viewPayment")}
                  </Button>
                  {onReject === undefined ? null : (
                    <Button variant="destructive-soft" size="sm" onClick={onReject}>
                      {t("payments.reversal.detail.reject")}
                    </Button>
                  )}
                  {onApprove === undefined ? null : (
                    <Button variant="success" size="sm" onClick={onApprove}>
                      {t("payments.reversal.detail.approve")}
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
            {t("payments.reversal.detail.loading")}
          </p>
          <Skeleton className="h-24 w-full" />
          <Skeleton className="h-24 w-full" />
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
          {state.request.status === "PENDING" ? (
            <Alert variant="warning">
              <p>{t("payments.reversal.detail.pendingNote", { date: formatInstant(state.request.expiresAt) })}</p>
              {state.isRequester ? <p className="mt-1">{t("payments.reversal.detail.ownRequestNote")}</p> : null}
            </Alert>
          ) : null}
          {state.request.status === "EXPIRED" ? (
            <Alert variant="info">
              <p>{t("payments.reversal.detail.expiredNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "APPROVED" ? (
            <Alert variant="info">
              <p>{t("payments.reversal.detail.approvedNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "REJECTED" ? (
            <Alert variant="info">
              <p>{t("payments.reversal.detail.rejectedNote")}</p>
            </Alert>
          ) : null}
          <h3 className="text-base font-semibold text-text-primary">{t("payments.reversal.detail.summaryHeading")}</h3>
          <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
            <dt className="text-text-secondary">{t("payments.reversal.detail.fields.student")}</dt>
            <dd>{state.request.studentCode ?? none}</dd>
            <dt className="text-text-secondary">{t("payments.reversal.detail.fields.amount")}</dt>
            <dd className="text-right">
              <MoneyAmount value={state.request.amount} emphasis="strong" />
            </dd>
            <dt className="text-text-secondary">{t("payments.reversal.detail.fields.reason")}</dt>
            <dd className="whitespace-pre-wrap">{state.request.reason}</dd>
            <dt className="text-text-secondary">{t("payments.reversal.detail.fields.requestedBy")}</dt>
            <dd className="break-all">{state.requester}</dd>
            <dt className="text-text-secondary">{t("payments.reversal.detail.fields.requestedAt")}</dt>
            <dd>{formatInstant(state.request.requestedAt)}</dd>
            <dt className="text-text-secondary">{t("payments.reversal.detail.fields.expiresAt")}</dt>
            <dd>{formatInstant(state.request.expiresAt)}</dd>
          </dl>
          {state.request.decision === undefined ? null : (
            <>
              <h3 className="text-base font-semibold text-text-primary">{t("payments.reversal.detail.decisionHeading")}</h3>
              <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
                <dt className="text-text-secondary">{t("payments.reversal.detail.fields.decision")}</dt>
                <dd>{t(`payments.reversal.detail.decisionKinds.${state.request.decision.kind}`)}</dd>
                <dt className="text-text-secondary">{t("payments.reversal.detail.fields.decidedBy")}</dt>
                <dd className="break-all">{state.request.decision.decidedBy}</dd>
                <dt className="text-text-secondary">{t("payments.reversal.detail.fields.decidedAt")}</dt>
                <dd>{formatInstant(state.request.decision.decidedAt)}</dd>
                {state.request.decision.reason == null ? null : (
                  <>
                    <dt className="text-text-secondary">{t("payments.reversal.detail.fields.decisionReason")}</dt>
                    <dd className="whitespace-pre-wrap">{state.request.decision.reason}</dd>
                  </>
                )}
              </dl>
            </>
          )}
        </>
      )}
    </section>
  );
}
