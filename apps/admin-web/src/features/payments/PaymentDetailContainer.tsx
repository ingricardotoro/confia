import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { studentStatementPath } from "../../shared/navigation/statement-paths.ts";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { invoicePath, INVOICE_ISSUED_STATE } from "../../shared/navigation/invoice-paths.ts";
import { ConfirmPaymentContainer, RejectPaymentContainer } from "./DecisionContainers.tsx";
import { PaymentDetailView, type PaymentDetailState, type PaymentInvoiceState } from "./components/PaymentDetailView.tsx";
import { emissionPointsOf, type EmissionPoint } from "./invoice-model.ts";
import { IssueInvoiceContainer } from "./IssueInvoiceContainer.tsx";
import { PAYMENTS_PATHS, paymentReversalPath } from "./payments-paths.ts";
import { ReversalRequestContainer } from "./ReversalRequestContainer.tsx";
import { mayOfferReversal } from "./reversal-model.ts";
import { useActiveCaiRanges, usePaymentInvoice } from "./use-invoice-queries.ts";
import { usePaymentDetail } from "./use-payment-queries.ts";

export interface PaymentDetailContainerProps {
  readonly paymentId: string;
}

type Decision = "confirm" | "reject";

/**
 * One payment with its allocations and its decision. A declared transfer offers Confirm and Reject, each an explicit dialog, only to a session
 * with `payments:approve`. The interface cannot know who registered the payment, so the server still decides: it refuses that person and anyone
 * without the permission, and the dialog says so. When the server confirms, the payment is read again before the dialog closes, and the person is told.
 * A confirmed payment with no request in force offers «Solicitar reverso» to a session with `payments:void`; a request in force is shown and opens its page.
 *
 * A confirmed payment also carries its invoice (invoicing-invoice-issuance cut). The page asks for the invoice of the payment, with `invoicing:read`; when it
 * exists the page offers «Ver factura», and when it does not and the session holds `invoicing:create` too, it reads the active emission points of invoices and offers
 * «Emitir factura» (or says there is none, and offers nothing). Nothing is offered while the lookup is unknown, so no one issues a second invoice by guessing. Issuing
 * is an explicit dialog; the server decides again (the permission, the state of the payment, the range, one invoice per payment), and when it confirms the person
 * goes to the invoice with a notice.
 */
export function PaymentDetailContainer({ paymentId }: PaymentDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const canApprove = can("payments:approve");
  const canVoid = can("payments:void");
  const canReadInvoices = can("invoicing:read");
  const canIssueInvoice = can("invoicing:create");
  const detail = usePaymentDetail(paymentId);
  const [deciding, setDeciding] = useState<Decision>();
  const [requestingReversal, setRequestingReversal] = useState(false);
  const [notice, setNotice] = useState<ResourceNotice>();
  // The emission points the dialog was opened with: the dialog keeps its refusal on screen even if the page reads again and the offer changes under it.
  const [issuingFrom, setIssuingFrom] = useState<readonly EmissionPoint[]>();
  const confirmed = detail.data?.status === "confirmed";
  // The credit a credit note left is not invoiced (the database refuses it): nothing about invoices is asked or offered for it.
  const lookupEnabled = confirmed && canReadInvoices && detail.data?.method !== "CREDIT_NOTE";
  const invoiceLookup = usePaymentInvoice(paymentId, lookupEnabled);
  // A voided invoice no longer stands for the payment: it may be invoiced again, so only the invoice in force is offered.
  const existingInvoice = invoiceLookup.data?.items.find((invoice) => invoice.status !== "voided");
  const rangesEnabled = lookupEnabled && canIssueInvoice && invoiceLookup.isSuccess && existingInvoice === undefined;
  const ranges = useActiveCaiRanges(rangesEnabled);

  function stateOf(): PaymentDetailState {
    if (detail.data !== undefined) return { kind: "ready", payment: detail.data };
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("payments.detail.notFoundTitle"), description: t("payments.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("payments.detail.forbiddenTitle"), description: t("payments.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("payments.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const emissionPoints = ranges.data === undefined ? [] : emissionPointsOf(ranges.data.items);

  function invoiceStateOf(): PaymentInvoiceState | undefined {
    if (!lookupEnabled) return undefined;
    if (invoiceLookup.isError) return { kind: "lookup-failed", onRetry: () => void invoiceLookup.refetch() };
    if (invoiceLookup.data === undefined) return { kind: "checking" };
    if (existingInvoice !== undefined) {
      return { kind: "view", number: existingInvoice.number, onView: () => void navigate({ to: invoicePath(existingInvoice.id) }) };
    }
    if (!canIssueInvoice) return undefined;
    if (ranges.isError) return { kind: "ranges-failed", onRetry: () => void ranges.refetch() };
    if (ranges.data === undefined) return { kind: "checking" };
    if (emissionPoints.length === 0) return { kind: "no-range" };
    return {
      kind: "issue",
      onIssue: () => {
        setNotice(undefined);
        setIssuingFrom(emissionPoints);
      },
    };
  }

  const state = stateOf();
  const payment = state.kind === "ready" ? state.payment : undefined;
  const decidable = payment?.status === "declared" && canApprove;
  const mayRequestReversal = payment !== undefined && canVoid && mayOfferReversal(payment);
  const open = (decision: Decision) => () => {
    setNotice(undefined);
    setDeciding(decision);
  };

  return (
    <>
      <PaymentDetailView
        state={state}
        backHref={PAYMENTS_PATHS.list}
        onBack={() => void navigate({ to: PAYMENTS_PATHS.list })}
        notice={notice}
        onConfirm={decidable ? open("confirm") : undefined}
        onReject={decidable ? open("reject") : undefined}
        onRequestReversal={
          mayRequestReversal
            ? () => {
                setNotice(undefined);
                setRequestingReversal(true);
              }
            : undefined
        }
        onViewReversal={(requestId) => void navigate({ to: paymentReversalPath(requestId) })}
        onViewStatement={(studentId) => void navigate({ to: studentStatementPath(studentId) })}
        invoice={confirmed ? invoiceStateOf() : undefined}
      />
      {payment === undefined || !confirmed || issuingFrom === undefined ? null : (
        <IssueInvoiceContainer
          payment={payment}
          emissionPoints={issuingFrom}
          onClose={() => {
            setIssuingFrom(undefined);
          }}
          onIssued={(invoice) => {
            setIssuingFrom(undefined);
            // The router types the history state as an interface the app does not extend, so the state is passed as the router takes it.
            void navigate({ to: invoicePath(invoice.id), state: INVOICE_ISSUED_STATE as never });
          }}
        />
      )}
      {payment === undefined || !mayRequestReversal || !requestingReversal ? null : (
        <ReversalRequestContainer
          payment={payment}
          onClose={() => {
            setRequestingReversal(false);
          }}
          onRequested={() => {
            setRequestingReversal(false);
            setNotice({ tone: "success", message: t("payments.reversal.request.requestedNotice") });
          }}
        />
      )}
      {payment === undefined || !decidable || deciding === undefined ? null : deciding === "confirm" ? (
        <ConfirmPaymentContainer
          payment={payment}
          onClose={() => {
            setDeciding(undefined);
          }}
          onConfirmed={() => {
            setNotice({ tone: "success", message: t("payments.confirm.confirmedNotice") });
            setDeciding(undefined);
          }}
        />
      ) : (
        <RejectPaymentContainer
          payment={payment}
          onClose={() => {
            setDeciding(undefined);
          }}
          onRejected={() => {
            setNotice({ tone: "success", message: t("payments.reject.rejectedNotice") });
            setDeciding(undefined);
          }}
        />
      )}
    </>
  );
}
