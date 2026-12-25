import { Alert, Button } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { InvoiceStatus, InvoiceVoidRequest } from "../invoicing-types.ts";
import { InvoiceVoidRequestSummary } from "./InvoiceVoidRequestSummary.tsx";
import { InvoiceVoidStatusBadge } from "./InvoiceVoidStatusBadge.tsx";

/** What the invoice detail offers about the void. Each action is present only when the person may do it; the server decides again. */
export interface InvoiceVoidActions {
  /** Opens the request form. Absent when the person may not ask or the invoice cannot be voided. */
  readonly onRequest?: (() => void) | undefined;
  /** Open the decision dialogs of the pending request. Absent unless the person may decide it. */
  readonly onApprove?: (() => void) | undefined;
  readonly onReject?: (() => void) | undefined;
  /** The address of the request and the way to open it. */
  readonly requestHref?: string | undefined;
  readonly onViewRequest?: (() => void) | undefined;
  /** Whether the person looking asked for the pending request, or issued the invoice: another person must decide it. */
  readonly isRequester: boolean;
  readonly isIssuer: boolean;
}

export interface InvoiceVoidPanelProps {
  readonly status: InvoiceStatus;
  readonly request: InvoiceVoidRequest | undefined;
  readonly actions: InvoiceVoidActions;
}

/**
 * What the invoice says of its void: that it is voided (its number stays consumed), the latest request with its state, reason and decision, a note on who
 * must decide a pending one, and the actions the person may take. It is shown only when there is something to say or to do, so a person who can neither
 * ask nor decide, on an invoice nobody asked to void, sees nothing about it.
 */
export function InvoiceVoidPanel({ status, request, actions }: InvoiceVoidPanelProps) {
  const { t } = useAdminText();
  const { onRequest, onApprove, onReject, requestHref, onViewRequest, isRequester, isIssuer } = actions;
  if (request === undefined && status !== "voided" && onRequest === undefined) return null;

  return (
    <section aria-labelledby="invoice-void-heading" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <h3 id="invoice-void-heading" className="text-base font-semibold text-text-primary">
            {t("invoicing.voids.panel.heading")}
          </h3>
          {request === undefined ? null : <InvoiceVoidStatusBadge status={request.status} />}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {onViewRequest === undefined || requestHref === undefined ? null : (
            <a
              href={requestHref}
              className="text-sm font-medium text-text-primary underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
              onClick={(event) => {
                if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
                event.preventDefault();
                onViewRequest();
              }}
            >
              {t("invoicing.voids.panel.viewRequest")}
            </a>
          )}
          {onReject === undefined ? null : (
            <Button variant="destructive-soft" size="sm" onClick={onReject}>
              {t("invoicing.voids.panel.reject")}
            </Button>
          )}
          {onApprove === undefined ? null : (
            <Button variant="destructive" size="sm" onClick={onApprove}>
              {t("invoicing.voids.panel.approve")}
            </Button>
          )}
          {onRequest === undefined ? null : (
            <Button variant="secondary" size="sm" onClick={onRequest}>
              {t("invoicing.voids.panel.request")}
            </Button>
          )}
        </div>
      </div>
      {status === "voided" ? (
        <Alert variant="info">
          <p>{t("invoicing.voids.panel.voidedNote")}</p>
        </Alert>
      ) : null}
      {request === undefined ? (
        status === "voided" ? null : (
          <p className="text-sm text-text-secondary">{t("invoicing.voids.panel.noneNote")}</p>
        )
      ) : (
        <>
          {request.status === "PENDING" ? (
            <Alert variant="warning">
              <p>{t("invoicing.voids.panel.pendingNote", { date: formatInstant(request.expiresAt) })}</p>
              {isRequester ? <p className="mt-1">{t("invoicing.voids.panel.ownRequestNote")}</p> : null}
              {isIssuer && !isRequester ? <p className="mt-1">{t("invoicing.voids.panel.issuerNote")}</p> : null}
            </Alert>
          ) : null}
          {request.status === "REJECTED" ? (
            <Alert variant="info">
              <p>{t("invoicing.voids.panel.rejectedNote")}</p>
            </Alert>
          ) : null}
          {request.status === "EXPIRED" ? (
            <Alert variant="info">
              <p>{t("invoicing.voids.panel.expiredNote")}</p>
            </Alert>
          ) : null}
          <InvoiceVoidRequestSummary request={request} isRequester={isRequester} label={t("invoicing.voids.panel.heading")} />
        </>
      )}
    </section>
  );
}
