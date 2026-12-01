import { Alert, Breadcrumb, Button, ErrorState, MoneyAmount, PageHeader, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import type { ManualCharge } from "../charges-types.ts";
import { ManualChargeStatusBadge } from "./ManualChargeStatusBadge.tsx";

export type ManualChargeDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a request that is not in this institution (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  /** `requester` says who asked, already worded; `isRequester` is whether the person looking is that account. */
  | { readonly kind: "ready"; readonly request: ManualCharge; readonly requester: string; readonly isRequester: boolean };

export interface ManualChargeDetailViewProps {
  readonly state: ManualChargeDetailState;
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
 * One manual charge request with its decision. A pending request offers Approve and Reject when it is given the actions (the person holds the permission
 * and is not the requester), and says it changes nothing yet; an approved one says the charge is in the account. The amounts are the ones the server
 * computed and rounded: nothing here adds, subtracts or rounds one. The dates are the server's own, shown as they arrived.
 */
export function ManualChargeDetailView({ state, backHref, onBack, notice, onApprove, onReject, onViewStudentCharges }: ManualChargeDetailViewProps) {
  const { t } = useAdminText();
  const request = state.kind === "ready" ? state.request : undefined;
  const concept = request === undefined ? undefined : (request.conceptName ?? request.conceptCode ?? undefined);
  const title = request === undefined ? t("charges.manualCharge.list.heading") : concept === undefined ? t("charges.manualCharge.detail.headingNoConcept") : t("charges.manualCharge.detail.heading", { concept });
  const none = t("charges.manualCharge.detail.noValue");

  return (
    <section aria-labelledby="manual-charge-heading" className="flex flex-col gap-3">
      <PageHeader
        title={title}
        headingLevel={2}
        headingId="manual-charge-heading"
        {...(request === undefined ? {} : { status: <ManualChargeStatusBadge status={request.status} size="md" /> })}
        breadcrumb={
          request === undefined ? (
            <BackLink href={backHref} label={t("charges.manualCharge.detail.back")} onBack={onBack} />
          ) : (
            <Breadcrumb
              label={t("shell.breadcrumbLabel")}
              items={[
                { id: "requests", label: t("charges.manualCharge.list.heading"), href: backHref, onNavigate: onBack },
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
                    {t("charges.manualCharge.detail.viewStudentCharges")}
                  </Button>
                  {onReject === undefined ? null : (
                    <Button variant="destructive-soft" size="sm" onClick={onReject}>
                      {t("charges.manualCharge.detail.reject")}
                    </Button>
                  )}
                  {onApprove === undefined ? null : (
                    <Button variant="success" size="sm" onClick={onApprove}>
                      {t("charges.manualCharge.detail.approve")}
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
            {t("charges.manualCharge.detail.loading")}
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
              <p>{t("charges.manualCharge.detail.pendingNote", { date: formatInstant(state.request.expiresAt) })}</p>
              {state.isRequester ? <p className="mt-1">{t("charges.manualCharge.detail.ownRequestNote")}</p> : null}
            </Alert>
          ) : null}
          {state.request.status === "EXPIRED" ? (
            <Alert variant="info">
              <p>{t("charges.manualCharge.detail.expiredNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "APPROVED" ? (
            <Alert variant="info">
              <p>{t("charges.manualCharge.detail.approvedNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "REJECTED" ? (
            <Alert variant="info">
              <p>{t("charges.manualCharge.detail.rejectedNote")}</p>
            </Alert>
          ) : null}
          <h3 className="text-base font-semibold text-text-primary">{t("charges.manualCharge.detail.summaryHeading")}</h3>
          <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.student")}</dt>
            <dd>{state.request.studentCode ?? none}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.concept")}</dt>
            <dd>{concept ?? none}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.period")}</dt>
            <dd>{state.request.periodLabel}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.dueOn")}</dt>
            <dd>{formatIsoDate(state.request.dueOn)}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.reason")}</dt>
            <dd className="whitespace-pre-wrap">{state.request.reason}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.requestedBy")}</dt>
            <dd className="break-all">{state.requester}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.requestedAt")}</dt>
            <dd>{formatInstant(state.request.requestedAt)}</dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.expiresAt")}</dt>
            <dd>{formatInstant(state.request.expiresAt)}</dd>
          </dl>
          <h3 className="text-base font-semibold text-text-primary">{t("charges.manualCharge.detail.amountsHeading")}</h3>
          <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.base")}</dt>
            <dd className="text-right">
              <MoneyAmount value={state.request.base} />
            </dd>
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.tax")}</dt>
            <dd className="text-right">
              <MoneyAmount value={state.request.tax} />
            </dd>
            {state.request.taxRatePercent == null ? null : (
              <>
                <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.taxRate")}</dt>
                <dd className="text-right tabular-nums">{state.request.taxRatePercent}</dd>
              </>
            )}
            <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.total")}</dt>
            <dd className="text-right">
              <MoneyAmount value={state.request.total} emphasis="strong" />
            </dd>
          </dl>
          {state.request.decision === undefined ? null : (
            <>
              <h3 className="text-base font-semibold text-text-primary">{t("charges.manualCharge.detail.decisionHeading")}</h3>
              <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-lg border border-border-subtle bg-bg-surface p-4 text-sm">
                <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.decision")}</dt>
                <dd>{t(`charges.manualCharge.detail.decisionKinds.${state.request.decision.kind}`)}</dd>
                <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.decidedBy")}</dt>
                <dd className="break-all">{state.request.decision.decidedBy}</dd>
                <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.decidedAt")}</dt>
                <dd>{formatInstant(state.request.decision.decidedAt)}</dd>
                {state.request.decision.reason == null ? null : (
                  <>
                    <dt className="text-text-secondary">{t("charges.manualCharge.detail.fields.decisionReason")}</dt>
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
