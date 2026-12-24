import { Alert, Badge, Breadcrumb, Button, Card, ErrorState, MoneyAmount, PageHeader, Skeleton } from "@confia/ui";
import type { ReactNode } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";
import type { ResourceNotice } from "../../../shared/resource-screen/components/ResourceScreen.tsx";
import { formatCount } from "../format-count.ts";
import type { CreditNote } from "../invoicing-types.ts";
import { CreditNoteLinesTable } from "./CreditNoteLinesTable.tsx";

export type CreditNoteDetailState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The answer was no and will stay no: a note that is not in this institution or not the person (404) or a missing permission (403). */
  | { readonly kind: "blocked"; readonly title: string; readonly description: string }
  | { readonly kind: "ready"; readonly note: CreditNote };

export interface CreditNoteDetailViewProps {
  readonly state: CreditNoteDetailState;
  /** What the person just did (the issuance of this note), already translated. */
  readonly notice?: ResourceNotice | undefined;
  /** Where the way back leads when the note is not known yet: the payments. Once it is, the way back is the invoice it corrects. */
  readonly backHref: string;
  readonly onBack: () => void;
  readonly invoiceHrefOf: (invoiceId: string) => string;
  readonly onViewInvoice: (invoiceId: string) => void;
  readonly onViewPayment: (paymentId: string) => void;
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
 * One credit note, as the server holds it and never otherwise: the full number, the invoice it corrects (a link), the reason with the words of the person, the
 * CAI, the authorized range and its deadline, the instant of issue in the time of Honduras, the account that issued it, the receiver (whose RTN is never in the
 * answer), the lines, the totals and the hash of the content. Every amount is the server own. The page says in words that the fiscal format is provisional.
 */
export function CreditNoteDetailView({ state, notice, backHref, onBack, invoiceHrefOf, onViewInvoice, onViewPayment }: CreditNoteDetailViewProps) {
  const { t } = useAdminText();
  const back = <BackLink href={backHref} label={t("invoicing.creditNotes.detail.backGeneric")} onBack={onBack} />;

  if (state.kind === "loading") {
    return (
      <section aria-labelledby="credit-note-heading" aria-busy="true" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.creditNotes.detail.heading")} headingLevel={2} headingId="credit-note-heading" breadcrumb={back} />
        <p role="status" className="sr-only">
          {t("invoicing.creditNotes.detail.loading")}
        </p>
        <Skeleton className="h-24 w-full" />
        <Skeleton className="h-32 w-full" />
        <Skeleton className="h-40 w-full" />
      </section>
    );
  }

  if (state.kind === "error") {
    return (
      <section aria-labelledby="credit-note-heading" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.creditNotes.detail.heading")} headingLevel={2} headingId="credit-note-heading" breadcrumb={back} />
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      </section>
    );
  }

  if (state.kind === "blocked") {
    return (
      <section aria-labelledby="credit-note-heading" className="flex flex-col gap-3">
        <PageHeader title={t("invoicing.creditNotes.detail.heading")} headingLevel={2} headingId="credit-note-heading" breadcrumb={back} />
        <Alert variant="warning">
          <p className="font-medium">{state.title}</p>
          <p className="mt-1">{state.description}</p>
        </Alert>
      </section>
    );
  }

  const { note } = state;
  const rtn = note.receiverHasRtn ? t("invoicing.invoices.detail.receiverRtnValues.present") : t("invoicing.invoices.detail.receiverRtnValues.absent");
  const invoiceLink = (
    <a
      href={invoiceHrefOf(note.originalInvoiceId)}
      className="font-identifier underline underline-offset-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
      onClick={(event) => {
        if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        onViewInvoice(note.originalInvoiceId);
      }}
    >
      {note.originalInvoiceNumber}
    </a>
  );

  return (
    <section aria-labelledby="credit-note-heading" className="flex flex-col gap-3">
      <PageHeader
        title={note.number}
        headingLevel={2}
        headingId="credit-note-heading"
        breadcrumb={
          <Breadcrumb
            label={t("shell.breadcrumbLabel")}
            items={[
              {
                id: "invoice",
                label: note.originalInvoiceNumber,
                href: invoiceHrefOf(note.originalInvoiceId),
                onNavigate: () => {
                  onViewInvoice(note.originalInvoiceId);
                },
              },
              { id: "credit-note", label: note.number },
            ]}
          />
        }
        status={
          <Badge variant="success" dot="filled" size="md">
            {t(`invoicing.creditNotes.detail.statuses.${note.status}`)}
          </Badge>
        }
        actions={
          <div className="flex flex-wrap gap-2">
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                onViewInvoice(note.originalInvoiceId);
              }}
            >
              {t("invoicing.creditNotes.detail.viewInvoice")}
            </Button>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                onViewPayment(note.paymentId);
              }}
            >
              {t("invoicing.creditNotes.detail.viewPayment")}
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
        <p className="font-medium">{t("invoicing.creditNotes.detail.provisionalTitle")}</p>
        <p className="mt-1">{t("invoicing.creditNotes.detail.provisionalNote")}</p>
      </Alert>
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.creditNotes.detail.summaryHeading")}</h3>
      <Card padding="sm">
        <dl aria-label={t("invoicing.creditNotes.detail.summary")} className="grid grid-cols-1 gap-x-4 gap-y-2 sm:grid-cols-3">
          <Item term={t("invoicing.creditNotes.detail.fields.number")}>
            <span className="font-identifier">{note.number}</span>
          </Item>
          <Item term={t("invoicing.creditNotes.detail.fields.originalInvoice")}>{invoiceLink}</Item>
          <Item term={t("invoicing.creditNotes.detail.fields.status")}>{t(`invoicing.creditNotes.detail.statuses.${note.status}`)}</Item>
          <Item term={t("invoicing.creditNotes.detail.fields.issuedAt")}>{formatInstant(note.issuedAt)}</Item>
          <Item term={t("invoicing.creditNotes.detail.fields.issuedBy")}>
            <span className="font-identifier break-all">{note.issuedBy}</span>
          </Item>
          <Item term={t("invoicing.creditNotes.detail.fields.reason")}>{t(`invoicing.creditNotes.reasons.${note.reason}`)}</Item>
          {note.reasonText == null || note.reasonText === "" ? null : (
            <div className="flex flex-col gap-0.5 sm:col-span-3">
              <dt className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{t("invoicing.creditNotes.detail.fields.reasonText")}</dt>
              <dd className="text-sm font-medium break-words text-text-primary">{note.reasonText}</dd>
            </div>
          )}
          <Item term={t("invoicing.creditNotes.detail.fields.cai")}>
            <span className="font-identifier">{note.cai}</span>
          </Item>
          <Item term={t("invoicing.creditNotes.detail.fields.authorizedRange")}>
            <span className="tabular-nums">{t("invoicing.creditNotes.detail.rangeValue", { from: formatCount(note.authorizedFrom), to: formatCount(note.authorizedTo) })}</span>
          </Item>
          <Item term={t("invoicing.creditNotes.detail.fields.issuanceDeadline")}>{formatIsoDate(note.issuanceDeadline)}</Item>
          <div className="flex flex-col gap-0.5 sm:col-span-3">
            <dt className="text-xs font-semibold tracking-caps text-text-secondary uppercase">{t("invoicing.creditNotes.detail.fields.contentHash")}</dt>
            <dd className="font-identifier text-sm font-medium break-all text-text-primary">{note.contentHash}</dd>
          </div>
        </dl>
      </Card>
      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
        <div className="flex flex-col gap-3">
          <h3 className="text-base font-semibold text-text-primary">{t("invoicing.creditNotes.detail.issuerHeading")}</h3>
          <Card padding="sm">
            <dl aria-label={t("invoicing.creditNotes.detail.issuer")} className="grid grid-cols-1 gap-y-2">
              <Item term={t("invoicing.creditNotes.detail.fields.issuerName")}>{note.issuer.name}</Item>
              <Item term={t("invoicing.creditNotes.detail.fields.issuerRtn")}>
                <span className="font-identifier">{note.issuer.rtn}</span>
              </Item>
              <Item term={t("invoicing.creditNotes.detail.fields.issuerAddress")}>{note.issuer.address}</Item>
            </dl>
          </Card>
        </div>
        <div className="flex flex-col gap-3">
          <h3 className="text-base font-semibold text-text-primary">{t("invoicing.creditNotes.detail.receiverHeading")}</h3>
          <Card padding="sm">
            <dl aria-label={t("invoicing.creditNotes.detail.receiver")} className="grid grid-cols-1 gap-y-2">
              <Item term={t("invoicing.creditNotes.detail.fields.receiverName")}>{note.receiverName}</Item>
              <Item term={t("invoicing.creditNotes.detail.fields.receiverRtn")}>{rtn}</Item>
            </dl>
          </Card>
        </div>
      </div>
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.creditNotes.detail.linesHeading")}</h3>
      <CreditNoteLinesTable
        lines={note.lines}
        emptyAction={{
          label: t("invoicing.creditNotes.detail.viewInvoice"),
          onAction: () => {
            onViewInvoice(note.originalInvoiceId);
          },
        }}
      />
      <h3 className="text-base font-semibold text-text-primary">{t("invoicing.creditNotes.detail.totalsHeading")}</h3>
      <Card padding="sm">
        <dl aria-label={t("invoicing.creditNotes.detail.totals")} className="ml-auto grid max-w-sm grid-cols-[1fr_auto] items-baseline gap-x-6 gap-y-1">
          <dt className="text-sm text-text-secondary">{t("invoicing.creditNotes.detail.fields.subtotal")}</dt>
          <dd className="text-right">
            <MoneyAmount value={note.subtotal} size="sm" />
          </dd>
          <dt className="text-sm text-text-secondary">{t("invoicing.creditNotes.detail.fields.discountTotal")}</dt>
          <dd className="text-right">
            <MoneyAmount value={note.discountTotal} size="sm" />
          </dd>
          <dt className="text-sm text-text-secondary">{t("invoicing.creditNotes.detail.fields.taxTotal")}</dt>
          <dd className="text-right">
            <MoneyAmount value={note.taxTotal} size="sm" />
          </dd>
          <dt className="border-t border-border-subtle pt-1 text-sm font-semibold text-text-primary">{t("invoicing.creditNotes.detail.fields.grandTotal")}</dt>
          <dd className="border-t border-border-subtle pt-1 text-right">
            <MoneyAmount value={note.grandTotal} size="md" emphasis="strong" />
          </dd>
        </dl>
      </Card>
    </section>
  );
}
