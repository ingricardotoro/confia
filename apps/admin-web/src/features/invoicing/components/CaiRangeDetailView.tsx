import { Alert, Breadcrumb, Button, Card, ErrorState, PageHeader, Skeleton } from "@confia/ui";
import type { ReactNode } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CaiRange } from "../../../shared/api/invoicing-operations.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { formatCount } from "../format-count.ts";
import { CaiAlertBadge, CaiStatusBadge } from "./CaiBadges.tsx";
import { ConsumptionBar } from "./ConsumptionBar.tsx";

export type CaiRangeDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  | { readonly kind: "ready"; readonly range: CaiRange };

export interface CaiRangeDetailViewProps {
  readonly state: CaiRangeDetailState;
  /** The result of the last action of the person (an activation or a suspension), already translated. */
  readonly notice?: ResourceNotice | undefined;
  readonly backHref: string;
  readonly onBack: () => void;
  /** Present when the range is pending, the person may approve and did not register it: the action that opens the dialog. The server decides again. */
  readonly onActivate?: (() => void) | undefined;
  /** Present when the range is pending or active and the person may approve. */
  readonly onSuspend?: (() => void) | undefined;
}

function Item({ term, children }: { readonly term: string; readonly children: ReactNode }) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{term}</dt>
      <dd className="text-sm font-medium text-text-primary">{children}</dd>
    </div>
  );
}

/**
 * One CAI range with everything the server holds of it and its consumption as of today in Honduras. A pending range offers Activar (to whoever
 * may approve and did not register it) and Suspender; an active one offers Suspender. The percentage, the days and the levels are the server's, written
 * as they arrived, and the alert level is text. A pending, expired, suspended or exhausted range says in a note what that means.
 */
export function CaiRangeDetailView({ state, notice, backHref, onBack, onActivate, onSuspend }: CaiRangeDetailViewProps) {
  const { t } = useAdminText();
  const back = <BackLink href={backHref} label={t("invoicing.caiRanges.detail.back")} onBack={onBack} />;

  if (state.kind === "loading") {
    return (
      <section aria-labelledby="cai-range-heading" aria-busy="true" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.caiRanges.heading")} headingLevel={2} headingId="cai-range-heading" breadcrumb={back} />
        <Skeleton className="h-24 w-full" />
        <Skeleton className="h-32 w-full" />
      </section>
    );
  }

  if (state.kind === "error") {
    return (
      <section aria-labelledby="cai-range-heading" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.caiRanges.heading")} headingLevel={2} headingId="cai-range-heading" breadcrumb={back} />
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      </section>
    );
  }

  const { range } = state;
  const { consumption } = range;
  const none = t("invoicing.caiRanges.detail.noValue");
  const note =
    range.status === "pending"
      ? "invoicing.caiRanges.detail.pendingNote"
      : range.status === "expired"
        ? "invoicing.caiRanges.detail.expiredNote"
        : range.status === "suspended"
          ? "invoicing.caiRanges.detail.suspendedNote"
          : range.status === "exhausted"
            ? "invoicing.caiRanges.detail.exhaustedNote"
            : undefined;

  return (
    <section aria-labelledby="cai-range-heading" className="flex flex-col gap-3">
      <PageHeader
        title={range.cai}
        headingLevel={2}
        headingId="cai-range-heading"
        breadcrumb={
          <Breadcrumb
            label={t("shell.breadcrumbLabel")}
            items={[
              { id: "ranges", label: t("invoicing.caiRanges.heading"), href: backHref, onNavigate: onBack },
              { id: "range", label: range.cai },
            ]}
          />
        }
        status={<CaiStatusBadge status={range.status} size="md" />}
        actions={
          <>
            {onActivate === undefined ? null : (
              <Button variant="success" size="sm" aria-label={t("invoicing.caiRanges.detail.activateFor", { cai: range.cai })} onClick={onActivate}>
                {t("invoicing.caiRanges.detail.activate")}
              </Button>
            )}
            {onSuspend === undefined ? null : (
              <Button variant="destructive" size="sm" aria-label={t("invoicing.caiRanges.detail.suspendFor", { cai: range.cai })} onClick={onSuspend}>
                {t("invoicing.caiRanges.detail.suspend")}
              </Button>
            )}
          </>
        }
      />
      <div aria-live="polite" aria-atomic="true" className="empty:-mt-3">
        {notice === undefined ? null : (
          <Alert variant={notice.tone === "error" ? "destructive" : "info"}>
            <p>{notice.message}</p>
            {notice.traceId === undefined ? null : <p className="mt-1">{t("resource.trace", { traceId: notice.traceId })}</p>}
          </Alert>
        )}
      </div>
      {note === undefined ? null : (
        <Alert variant="warning">
          <p>{t(note)}</p>
        </Alert>
      )}
      <Card padding="sm">
        <dl aria-label={t("invoicing.caiRanges.detail.summary")} className="grid grid-cols-1 gap-x-4 gap-y-2 sm:grid-cols-3">
          <Item term={t("invoicing.caiRanges.detail.fields.cai")}>
            <span className="font-identifier">{range.cai}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.documentType")}>{t(`invoicing.caiRanges.documentTypes.${range.documentType}`)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.status")}>
            <CaiStatusBadge status={range.status} />
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.establishment")}>
            <span className="font-identifier">{range.establishmentCode}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.emissionPoint")}>
            <span className="font-identifier">{range.emissionPointCode}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.range")}>
            <span className="tabular-nums">{t("invoicing.caiRanges.rangeValue", { from: formatCount(range.rangeFrom), to: formatCount(range.rangeTo) })}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.currentNumber")}>
            <span className="tabular-nums">{formatCount(range.currentNumber)}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.authorizedOn")}>{formatIsoDate(range.authorizedOn)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.issuanceDeadline")}>{formatIsoDate(range.issuanceDeadline)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.registeredAt")}>{formatInstant(range.createdAt)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.registeredBy")}>
            <span className="font-identifier">{range.registeredBy}</span>
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.activatedAt")}>{range.activatedAt == null ? none : formatInstant(range.activatedAt)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.activatedBy")}>
            {range.activatedBy == null ? none : <span className="font-identifier">{range.activatedBy}</span>}
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.suspendedAt")}>{range.suspendedAt == null ? none : formatInstant(range.suspendedAt)}</Item>
          <Item term={t("invoicing.caiRanges.detail.fields.suspendedBy")}>
            {range.suspendedBy == null ? none : <span className="font-identifier">{range.suspendedBy}</span>}
          </Item>
          <Item term={t("invoicing.caiRanges.detail.fields.suspensionReason")}>{range.suspensionReason == null ? none : range.suspensionReason}</Item>
        </dl>
      </Card>
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.caiRanges.detail.consumptionHeading")}</h3>
      <Card padding="sm">
        <div className="flex flex-col gap-3">
          <ConsumptionBar cai={range.cai} consumption={consumption} />
          <dl aria-label={t("invoicing.caiRanges.detail.consumptionSummary")} className="grid grid-cols-1 gap-x-4 gap-y-2 sm:grid-cols-3">
            <Item term={t("invoicing.caiRanges.detail.fields.total")}>
              <span className="tabular-nums">{formatCount(consumption.total)}</span>
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.consumed")}>
              <span className="tabular-nums">{formatCount(consumption.consumed)}</span>
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.remaining")}>
              <span className="tabular-nums">{formatCount(consumption.remaining)}</span>
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.percent")}>
              <span className="tabular-nums">{t("invoicing.caiRanges.consumptionText", { percent: consumption.percentConsumed })}</span>
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.daysRemaining")}>
              <span className="tabular-nums">{t("invoicing.caiRanges.daysValue", { count: consumption.daysRemaining })}</span>
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.alertLevel")}>
              <CaiAlertBadge level={consumption.alertLevel} />
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.consumptionLevel")}>
              <CaiAlertBadge level={consumption.consumptionLevel} />
            </Item>
            <Item term={t("invoicing.caiRanges.detail.fields.deadlineLevel")}>
              <CaiAlertBadge level={consumption.deadlineLevel} />
            </Item>
          </dl>
        </div>
      </Card>
    </section>
  );
}
