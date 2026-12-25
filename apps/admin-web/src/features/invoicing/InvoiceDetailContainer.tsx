import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { CREDIT_NOTE_ISSUED_STATE, creditNotePath } from "../../shared/navigation/invoice-paths.ts";
import { PAYMENTS_PATH, paymentPath } from "../../shared/navigation/payment-paths.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { InvoiceDetailView, type InvoiceDetailState } from "./components/InvoiceDetailView.tsx";
import { mayOfferCreditNote } from "./credit-note-model.ts";
import { ApproveInvoiceVoidContainer, RejectInvoiceVoidContainer } from "./InvoiceVoidDecisionContainers.tsx";
import { mayOfferVoidDecision, mayOfferVoidRequest } from "./invoice-void-model.ts";
import { voidRequestPath } from "./invoicing-paths.ts";
import { IssueCreditNoteContainer } from "./IssueCreditNoteContainer.tsx";
import { RequestInvoiceVoidContainer } from "./RequestInvoiceVoidContainer.tsx";
import { useInvoiceDetail } from "./use-invoice-queries.ts";

type VoidDialog = "request" | "approve" | "reject";

export interface InvoiceDetailContainerProps {
  readonly invoiceId: string;
  /** The person arrives from the issuance of this invoice: the page says that it was just issued. */
  readonly issued?: boolean;
}

/**
 * One invoice. An invoice is never edited or deleted, and its void is a later cut. The one write it offers is «Emitir nota de crédito» (invoicing-credit-notes
 * cut), to a session with `invoicing:void`, on an invoice that is not voided and has something left to credit: an explicit two-step dialog, and the server decides
 * again (the permission, that the person is not who issued the invoice, what is left of each line, the range of credit notes). Otherwise it shows what the server
 * holds, as it holds it (with the credit notes of the invoice and what is left of each line), and links back to the payment it came from. A person who arrives from the issuance is told that the
 * invoice was just issued. The interface hides nothing the server would refuse beyond the route guard (`invoicing:read`): the server decides who reads
 * which invoice, and answers 404 for one that is not in reach.
 */
export function InvoiceDetailContainer({ invoiceId, issued = false }: InvoiceDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can, accountId } = usePermissions();
  const detail = useInvoiceDetail(invoiceId);
  const [crediting, setCrediting] = useState(false);
  const [voiding, setVoiding] = useState<VoidDialog>();
  const [voidNotice, setVoidNotice] = useState<ResourceNotice>();

  function stateOf(): InvoiceDetailState {
    if (detail.data !== undefined) return { kind: "ready", invoice: detail.data };
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("invoicing.invoices.detail.notFoundTitle"), description: t("invoicing.invoices.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("invoicing.invoices.detail.forbiddenTitle"), description: t("invoicing.invoices.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("invoicing.invoices.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const issuedNotice: ResourceNotice | undefined =
    issued && state.kind === "ready" ? { tone: "success", message: t("invoicing.invoices.detail.issuedNotice", { number: state.invoice.number }) } : undefined;
  const notice = voidNotice ?? issuedNotice;

  const invoice = state.kind === "ready" ? state.invoice : undefined;
  const mayCredit = invoice !== undefined && can("invoicing:void") && mayOfferCreditNote(invoice);
  const voidRequest = invoice?.voidRequest;
  const mayAskVoid = invoice !== undefined && (can("invoicing:request-void") || can("invoicing:void")) && mayOfferVoidRequest(invoice);
  const mayDecideVoid = voidRequest !== undefined && can("invoicing:void") && mayOfferVoidDecision(voidRequest, accountId);
  const openVoid = (dialog: VoidDialog) => () => {
    setVoidNotice(undefined);
    setVoiding(dialog);
  };
  const voidDone = (key: "invoicing.voids.request.requestedNotice" | "invoicing.voids.approve.approvedNotice" | "invoicing.voids.reject.rejectedNotice") => () => {
    setVoiding(undefined);
    setVoidNotice({ tone: "success", message: t(key) });
  };

  return (
    <>
      <InvoiceDetailView
        state={state}
        notice={notice}
        backHref={PAYMENTS_PATH}
        onBack={() => void navigate({ to: PAYMENTS_PATH })}
        onViewPayment={(paymentId) => void navigate({ to: paymentPath(paymentId) })}
        onIssueCreditNote={
          mayCredit
            ? () => {
                setCrediting(true);
              }
            : undefined
        }
        creditNoteHrefOf={(note) => creditNotePath(note.id)}
        onViewCreditNote={(note) => void navigate({ to: creditNotePath(note.id) })}
        voidActions={{
          onRequest: mayAskVoid ? openVoid("request") : undefined,
          onApprove: mayDecideVoid ? openVoid("approve") : undefined,
          onReject: mayDecideVoid ? openVoid("reject") : undefined,
          ...(voidRequest === undefined ? {} : { requestHref: voidRequestPath(voidRequest.id), onViewRequest: () => void navigate({ to: voidRequestPath(voidRequest.id) }) }),
          isRequester: accountId !== undefined && voidRequest?.requestedBy === accountId,
          isIssuer: accountId !== undefined && invoice?.issuedBy === accountId,
        }}
      />
      {invoice === undefined || voiding === undefined ? null : voiding === "request" ? (
        <RequestInvoiceVoidContainer
          invoice={invoice}
          onClose={() => {
            setVoiding(undefined);
          }}
          onRequested={voidDone("invoicing.voids.request.requestedNotice")}
        />
      ) : voidRequest === undefined ? null : voiding === "approve" ? (
        <ApproveInvoiceVoidContainer
          request={voidRequest}
          onClose={() => {
            setVoiding(undefined);
          }}
          onDecided={voidDone("invoicing.voids.approve.approvedNotice")}
        />
      ) : (
        <RejectInvoiceVoidContainer
          request={voidRequest}
          onClose={() => {
            setVoiding(undefined);
          }}
          onDecided={voidDone("invoicing.voids.reject.rejectedNotice")}
        />
      )}
      {invoice === undefined || !crediting ? null : (
        <IssueCreditNoteContainer
          invoice={invoice}
          onClose={() => {
            setCrediting(false);
          }}
          onIssued={(note) => {
            setCrediting(false);
            // The router types the history state as an interface the app does not extend, so the state is passed as the router takes it.
            void navigate({ to: creditNotePath(note.id), state: CREDIT_NOTE_ISSUED_STATE as never });
          }}
        />
      )}
    </>
  );
}
