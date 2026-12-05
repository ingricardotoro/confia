import { Alert, Breadcrumb, Button, ErrorState, MoneyAmount, PageHeader, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import type { Adjustment } from "../charges-types.ts";
import { AdjustmentStatusBadge } from "./AdjustmentStatusBadge.tsx";

export type AdjustmentDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a request that is not in this institution (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  /** `requester` says who asked, already worded; `isRequester` is whether the person looking is that account. */
  | { readonly kind: "ready"; readonly request: Adjustment; readonly requester: string; readonly isRequester: boolean };

export interface AdjustmentDetailViewProps {
  readonly state: AdjustmentDetailState;
  readonly backHref: string;
  readonly onBack: () => void;
  /** The result of the last action of the person (an approval or a rejection), already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** Present when the request is pending, the person may decide it and did not make it: the actions that open the decision dialogs. The server decides who may decide. */
  readonly onApprove?: (() => void) | undefined;
  readonly onReject?: (() => void) | undefined;
  readonly onViewStudentCharges: (studentId: string) => void;
}

/**
 * One adjustment request with its decision. A pending request offers Approve and Reject when it is given the actions (the person holds `ledger:approve` and
 * is not the requester), and says it changes nothing yet; an approved one says what is owed on the charge dropped. The amount is the one the server holds:
 * nothing here adds, subtracts or rounds one. The dates are the server's own, shown as they arrived.
 */
export function AdjustmentDetailView({ state, backHref, onBack, notice, onApprove, onReject, onViewStudentCharges }: AdjustmentDetailViewProps) {
  const { t } = useAdminText();
  const request = state.kind === "ready" ? state.request : undefined;
  const concept = request === undefined ? undefined : (request.conceptName ?? request.conceptCode ?? undefined);
  const title =
    request === undefined ? t("charges.adjustment.list.heading") : concept === undefined ? t("charges.adjustment.detail.headingNoConcept") : t("charges.adjustment.detail.heading", { concept });
  const none = t("charges.adjustment.detail.noValue");

  return (
    <section aria-labelledby="adjustment-heading" className="flex flex-col gap-3">
      <PageHeader
        title={title}
        headingLevel={2}
        headingId="adjustment-heading"
        {...(request === undefined ? {} : { status: <AdjustmentStatusBadge status={request.status} size="md" /> })}
        breadcrumb={
          request === undefined ? (
            <BackLink href={backHref} label={t("charges.adjustment.detail.back")} onBack={onBack} />
          ) : (
            <Breadcrumb
              label={t("shell.breadcrumbLabel")}
              items={[
                { id: "requests", label: t("charges.adjustment.list.heading"), href: backHref, onNavigate: onBack },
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
                      onViewStudentCharges(request.studentId);
                    }}
                  >
                    {t("charges.adjustment.detail.viewStudentCharges")}
                  </Button>
                  {onReject === undefined ? null : (
                    <Button variant="destructive-soft" size="sm" onClick={onReject}>
                      {t("charges.adjustment.detail.reject")}
                    </Button>
                  )}
                  {onApprove === undefined ? null : (
                    <Button variant="success" size="sm" onClick={onApprove}>
                      {t("charges.adjustment.detail.approve")}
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
            {t("charges.adjustment.detail.loading")}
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
              <p>{t("charges.adjustment.detail.pendingNote", { date: formatInstant(state.request.expiresAt) })}</p>
              {state.isRequester ? <p className="mt-1">{t("charges.adjustment.detail.ownRequestNote")}</p> : null}
            </Alert>
          ) : null}
          {state.request.status === "EXPIRED" ? (
            <Alert variant="info">
              <p>{t("charges.adjustment.detail.expiredNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "APPROVED" ? (
            <Alert variant="info">
              <p>{t("charges.adjustment.detail.approvedNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "REJECTED" ? (
            <Alert variant="info">
              <p>{t("charges.adjustment.detail.rejectedNote")}</p>
            </Alert>
          ) : null}
          <h3 className="text-base font-semibold text-text-primary">{t("charges.adjustment.detail.summaryHeading")}</h3>
          <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.student")}</dt>
            <dd>{state.request.studentCode ?? none}</dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.concept")}</dt>
            <dd>{concept ?? none}</dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.period")}</dt>
            <dd>{state.request.periodLabel ?? none}</dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.amount")}</dt>
            <dd className="text-right">
              <MoneyAmount value={state.request.amount} emphasis="strong" />
            </dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.reason")}</dt>
            <dd className="whitespace-pre-wrap">{state.request.reason}</dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.requestedBy")}</dt>
            <dd className="break-all">{state.requester}</dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.requestedAt")}</dt>
            <dd>{formatInstant(state.request.requestedAt)}</dd>
            <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.expiresAt")}</dt>
            <dd>{formatInstant(state.request.expiresAt)}</dd>
          </dl>
          {state.request.decision === undefined ? null : (
            <>
              <h3 className="text-base font-semibold text-text-primary">{t("charges.adjustment.detail.decisionHeading")}</h3>
              <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
                <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.decision")}</dt>
                <dd>{t(`charges.adjustment.detail.decisionKinds.${state.request.decision.kind}`)}</dd>
                <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.decidedBy")}</dt>
                <dd className="break-all">{state.request.decision.decidedBy}</dd>
                <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.decidedAt")}</dt>
                <dd>{formatInstant(state.request.decision.decidedAt)}</dd>
                {state.request.decision.reason == null ? null : (
                  <>
                    <dt className="text-text-secondary">{t("charges.adjustment.detail.fields.decisionReason")}</dt>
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
