import { Alert, Badge, Breadcrumb, Button, Card, ErrorState, MoneyAmount, PageHeader, Skeleton } from "@confia/ui";
import type { ReactNode } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { formatCount } from "../format-count.ts";
import type { CreditNoteSummary, Invoice, InvoiceStatus } from "../invoicing-types.ts";
import { CreditNotesList } from "./CreditNotesList.tsx";
import { InvoiceLinesTable } from "./InvoiceLinesTable.tsx";
import { InvoiceVoidPanel, type InvoiceVoidActions } from "./InvoiceVoidPanel.tsx";

export type InvoiceDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: an invoice that is not in this institution or not the person (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  | { readonly kind: "ready"; readonly invoice: Invoice };

export interface InvoiceDetailViewProps {
  readonly state: InvoiceDetailState;
  /** What the person just did (the issuance of this invoice), already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** Where the way back leads: the payments, because an invoice is reached from the payment it was issued for. */
  readonly backHref: string;
  readonly onBack: () => void;
  readonly onViewPayment: (paymentId: string) => void;
  /** Opens the credit note form. Absent when the person may not issue one or the invoice has nothing left to credit: then no action is offered. */
  readonly onIssueCreditNote?: (() => void) | undefined;
  /** The address of a credit note of the invoice, and the way to open it. */
  readonly creditNoteHrefOf: (note: CreditNoteSummary) => string;
  readonly onViewCreditNote: (note: CreditNoteSummary) => void;
  /** What the person may do about the void of the invoice (ask, approve, reject, open the request). Absent: nothing, and the panel shows only what the invoice holds. */
  readonly voidActions?: InvoiceVoidActions | undefined;
}

const NO_VOID_ACTIONS: InvoiceVoidActions = { isRequester: false, isIssuer: false };

function Item({ term, children }: { readonly term: string; readonly children: ReactNode }) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{term}</dt>
      <dd className="text-sm font-medium text-text-primary">{children}</dd>
    </div>
  );
}

/** The status in text with a dot as a second carrier: an issued invoice is a filled green dot, a voided or credited one a hollow grey dot. */
function InvoiceStatusBadge({ status, size = "sm" }: { readonly status: InvoiceStatus; readonly size?: "sm" | "md" }) {
  const { t } = useAdminText();
  const label = t(`invoicing.invoices.statuses.${status}`);
  return status === "issued" ? (
    <Badge variant="success" dot="filled" size={size}>
      {label}
    </Badge>
  ) : (
    <Badge variant="neutral" dot="hollow" size={size}>
      {label}
    </Badge>
  );
}

/**
 * One invoice, as the server holds it and never otherwise: the full number, the CAI, the authorized range and its deadline, the instant of issue in the
 * time of Honduras, the issuer, the receiver (whose RTN is never in the answer, so only whether one exists is said), the lines, the totals and the hash of the
 * content. Every amount is the server own, written as it arrived. The page says in words that the fiscal format is provisional until the accountant validates it.
 */
export function InvoiceDetailView({ state, notice, backHref, onBack, onViewPayment, onIssueCreditNote, creditNoteHrefOf, onViewCreditNote, voidActions = NO_VOID_ACTIONS }: InvoiceDetailViewProps) {
  const { t } = useAdminText();
  const back = <BackLink href={backHref} label={t("invoicing.invoices.detail.back")} onBack={onBack} />;

  if (state.kind === "loading") {
    return (
      <section aria-labelledby="invoice-heading" aria-busy="true" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.invoices.heading")} headingLevel={2} headingId="invoice-heading" breadcrumb={back} />
        <p role="status" className="sr-only">
          {t("invoicing.invoices.detail.loading")}
        </p>
        <Skeleton className="h-24 w-full" />
        <Skeleton className="h-32 w-full" />
        <Skeleton className="h-40 w-full" />
      </section>
    );
  }

  if (state.kind === "error") {
    return (
      <section aria-labelledby="invoice-heading" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.invoices.heading")} headingLevel={2} headingId="invoice-heading" breadcrumb={back} />
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      </section>
    );
  }

  if (state.kind === "blocked") {
    return (
      <section aria-labelledby="invoice-heading" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.invoices.heading")} headingLevel={2} headingId="invoice-heading" breadcrumb={back} />
        <Alert variant="warning">
          <p className="font-medium">{state.title}</p>
          <p className="mt-1">{state.description}</p>
        </Alert>
      </section>
    );
  }

  const { invoice } = state;
  const rtn = invoice.receiverHasRtn ? t("invoicing.invoices.detail.receiverRtnValues.present") : t("invoicing.invoices.detail.receiverRtnValues.absent");

  return (
    <section aria-labelledby="invoice-heading" className="flex flex-col gap-3">
      <PageHeader
        title={invoice.number}
        headingLevel={2}
        headingId="invoice-heading"
        breadcrumb={
          <Breadcrumb
            label={t("shell.breadcrumbLabel")}
            items={[
              { id: "payments", label: t("payments.list.heading"), href: backHref, onNavigate: onBack },
              { id: "invoice", label: invoice.number },
            ]}
          />
        }
        status={<InvoiceStatusBadge status={invoice.status} size="md" />}
        actions={
          <div className="flex flex-wrap gap-2">
            {onIssueCreditNote === undefined ? null : (
              <Button variant="primary" size="sm" onClick={onIssueCreditNote}>
                {t("invoicing.creditNotes.issue")}
              </Button>
            )}
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                onViewPayment(invoice.paymentId);
              }}
            >
              {t("invoicing.invoices.detail.viewPayment")}
            </Button>
          </div>
        }
      />
      <div aria-live="polite" aria-atomic="true" className="empty:hidden">
        {notice === undefined ? null : (
          <Alert variant={notice.tone === "error" ? "destructive" : "info"}>
            <p>{notice.message}</p>
            {notice.traceId === undefined ? null : <p className="mt-1">{t("resource.trace", { traceId: notice.traceId })}</p>}
          </Alert>
        )}
      </div>
      <Alert variant="warning">
        <p className="font-medium">{t("invoicing.invoices.detail.provisionalTitle")}</p>
        <p className="mt-1">{t("invoicing.invoices.detail.provisionalNote")}</p>
      </Alert>
      <InvoiceVoidPanel status={invoice.status} request={invoice.voidRequest} actions={voidActions} />
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.invoices.detail.summaryHeading")}</h3>
      <Card padding="sm">
        <dl aria-label={t("invoicing.invoices.detail.summary")} className="grid grid-cols-1 gap-x-4 gap-y-2 sm:grid-cols-3">
          <Item term={t("invoicing.invoices.detail.fields.number")}>
            <span className="font-identifier">{invoice.number}</span>
          </Item>
          <Item term={t("invoicing.invoices.detail.fields.status")}>
            <InvoiceStatusBadge status={invoice.status} />
          </Item>
          <Item term={t("invoicing.invoices.detail.fields.issuedAt")}>{formatInstant(invoice.issuedAt)}</Item>
          <Item term={t("invoicing.invoices.detail.fields.cai")}>
            <span className="font-identifier">{invoice.cai}</span>
          </Item>
          <Item term={t("invoicing.invoices.detail.fields.authorizedRange")}>
            <span className="tabular-nums">{t("invoicing.invoices.detail.rangeValue", { from: formatCount(invoice.authorizedFrom), to: formatCount(invoice.authorizedTo) })}</span>
          </Item>
          <Item term={t("invoicing.invoices.detail.fields.issuanceDeadline")}>{formatIsoDate(invoice.issuanceDeadline)}</Item>
          <div className="flex flex-col gap-0.5 sm:col-span-3">
            <dt className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{t("invoicing.invoices.detail.fields.contentHash")}</dt>
            <dd className="font-identifier text-sm font-medium break-all text-text-primary">{invoice.contentHash}</dd>
          </div>
        </dl>
      </Card>
      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
        <div className="flex flex-col gap-3">
          <h3 className="text-base font-semibold text-text-primary">{t("invoicing.invoices.detail.issuerHeading")}</h3>
          <Card padding="sm">
            <dl aria-label={t("invoicing.invoices.detail.issuer")} className="grid grid-cols-1 gap-y-2">
              <Item term={t("invoicing.invoices.detail.fields.issuerName")}>{invoice.issuer.name}</Item>
              <Item term={t("invoicing.invoices.detail.fields.issuerRtn")}>
                <span className="font-identifier">{invoice.issuer.rtn}</span>
              </Item>
              <Item term={t("invoicing.invoices.detail.fields.issuerAddress")}>{invoice.issuer.address}</Item>
            </dl>
          </Card>
        </div>
        <div className="flex flex-col gap-3">
          <h3 className="text-base font-semibold text-text-primary">{t("invoicing.invoices.detail.receiverHeading")}</h3>
          <Card padding="sm">
            <dl aria-label={t("invoicing.invoices.detail.receiver")} className="grid grid-cols-1 gap-y-2">
              <Item term={t("invoicing.invoices.detail.fields.receiverName")}>{invoice.receiverName}</Item>
              <Item term={t("invoicing.invoices.detail.fields.receiverRtn")}>{rtn}</Item>
            </dl>
          </Card>
        </div>
      </div>
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.invoices.detail.linesHeading")}</h3>
      <InvoiceLinesTable
        lines={invoice.lines}
        emptyAction={{
          label: t("invoicing.invoices.detail.viewPayment"),
          onAction: () => {
            onViewPayment(invoice.paymentId);
          },
        }}
      />
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.invoices.detail.totalsHeading")}</h3>
      <Card padding="sm">
        <dl aria-label={t("invoicing.invoices.detail.totals")} className="ml-auto grid max-w-sm grid-cols-[1fr_auto] items-baseline gap-x-6 gap-y-1">
          <dt className="text-sm text-text-secondary">{t("invoicing.invoices.detail.fields.subtotal")}</dt>
          <dd className="text-right">
            <MoneyAmount value={invoice.subtotal} size="sm" />
          </dd>
          <dt className="text-sm text-text-secondary">{t("invoicing.invoices.detail.fields.discountTotal")}</dt>
          <dd className="text-right">
            <MoneyAmount value={invoice.discountTotal} size="sm" />
          </dd>
          <dt className="text-sm text-text-secondary">{t("invoicing.invoices.detail.fields.taxTotal")}</dt>
          <dd className="text-right">
            <MoneyAmount value={invoice.taxTotal} size="sm" />
          </dd>
          <dt className="border-t border-border-subtle pt-1 text-sm font-semibold text-text-primary">{t("invoicing.invoices.detail.fields.grandTotal")}</dt>
          <dd className="border-t border-border-subtle pt-1 text-right">
            <MoneyAmount value={invoice.grandTotal} size="md" emphasis="strong" />
          </dd>
        </dl>
      </Card>
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.creditNotes.heading")}</h3>
      <CreditNotesList
        notes={invoice.creditNotes ?? []}
        hrefOf={creditNoteHrefOf}
        onOpen={onViewCreditNote}
        emptyAction={
          onIssueCreditNote === undefined
            ? {
                label: t("invoicing.creditNotes.emptyViewPayment"),
                onAction: () => {
                  onViewPayment(invoice.paymentId);
                },
              }
            : { label: t("invoicing.creditNotes.emptyIssue"), onAction: onIssueCreditNote }
        }
      />
    </section>
  );
}
