import { Alert, Breadcrumb, Button, ErrorState, PageHeader, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import type { InvoiceVoidRequest } from "../invoicing-types.ts";
import { InvoiceVoidRequestSummary } from "./InvoiceVoidRequestSummary.tsx";
import { InvoiceVoidStatusBadge } from "./InvoiceVoidStatusBadge.tsx";

export type InvoiceVoidRequestDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a request that is not in this institution or not the person (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  /** `isRequester` and `isIssuer` say whether the person looking is the account that asked or the one that issued the invoice. */
  | { readonly kind: "ready"; readonly request: InvoiceVoidRequest; readonly isRequester: boolean; readonly isIssuer: boolean };

export interface InvoiceVoidRequestDetailViewProps {
  readonly state: InvoiceVoidRequestDetailState;
  readonly backHref: string;
  readonly onBack: () => void;
  /** The result of the last action of the person (an approval or a rejection), already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** Present when the request is pending and the person may decide it: the actions that open the decision dialogs. The server decides who may decide. */
  readonly onApprove?: (() => void) | undefined;
  readonly onReject?: (() => void) | undefined;
  readonly onViewInvoice: (invoiceId: string) => void;
}

/**
 * One request to void an invoice with its decision. A pending request offers Approve and Reject when it is given the actions and says that it changes
 * nothing yet; an approved one says the invoice is voided. The dates are the server's own, in the time of Honduras.
 */
export function InvoiceVoidRequestDetailView({ state, backHref, onBack, notice, onApprove, onReject, onViewInvoice }: InvoiceVoidRequestDetailViewProps) {
  const { t } = useAdminText();
  const request = state.kind === "ready" ? state.request : undefined;
  const title = request === undefined ? t("invoicing.voids.list.heading") : t("invoicing.voids.detail.heading", { number: request.invoiceNumber });

  return (
    <section aria-labelledby="invoice-void-request-heading" className="flex flex-col gap-3">
      <PageHeader
        title={title}
        headingLevel={2}
        headingId="invoice-void-request-heading"
        {...(request === undefined ? {} : { status: <InvoiceVoidStatusBadge status={request.status} size="md" /> })}
        breadcrumb={
          request === undefined ? (
            <BackLink href={backHref} label={t("invoicing.voids.detail.back")} onBack={onBack} />
          ) : (
            <Breadcrumb
              label={t("shell.breadcrumbLabel")}
              items={[
                { id: "requests", label: t("invoicing.voids.list.heading"), href: backHref, onNavigate: onBack },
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
                      onViewInvoice(request.invoiceId);
                    }}
                  >
                    {t("invoicing.voids.detail.viewInvoice")}
                  </Button>
                  {onReject === undefined ? null : (
                    <Button variant="destructive-soft" size="sm" onClick={onReject}>
                      {t("invoicing.voids.detail.reject")}
                    </Button>
                  )}
                  {onApprove === undefined ? null : (
                    <Button variant="destructive" size="sm" onClick={onApprove}>
                      {t("invoicing.voids.detail.approve")}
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
            {t("invoicing.voids.detail.loading")}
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
              <p>{t("invoicing.voids.detail.pendingNote", { date: formatInstant(state.request.expiresAt) })}</p>
              {state.isRequester ? <p className="mt-1">{t("invoicing.voids.detail.ownRequestNote")}</p> : null}
              {state.isIssuer && !state.isRequester ? <p className="mt-1">{t("invoicing.voids.detail.issuerNote")}</p> : null}
            </Alert>
          ) : null}
          {state.request.status === "EXPIRED" ? (
            <Alert variant="info">
              <p>{t("invoicing.voids.detail.expiredNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "APPROVED" ? (
            <Alert variant="info">
              <p>{t("invoicing.voids.detail.approvedNote")}</p>
            </Alert>
          ) : null}
          {state.request.status === "REJECTED" ? (
            <Alert variant="info">
              <p>{t("invoicing.voids.detail.rejectedNote")}</p>
            </Alert>
          ) : null}
          <h3 className="text-base font-semibold text-text-primary">{t("invoicing.voids.detail.summaryHeading")}</h3>
          <InvoiceVoidRequestSummary request={state.request} isRequester={state.isRequester} label={t("invoicing.voids.detail.summaryHeading")} withInvoice />
        </>
      )}
    </section>
  );
}
