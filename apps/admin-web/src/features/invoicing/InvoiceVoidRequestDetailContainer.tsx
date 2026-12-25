import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { invoicePath } from "../../shared/navigation/invoice-paths.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { InvoiceVoidRequestDetailView, type InvoiceVoidRequestDetailState } from "./components/InvoiceVoidRequestDetailView.tsx";
import { ApproveInvoiceVoidContainer, RejectInvoiceVoidContainer } from "./InvoiceVoidDecisionContainers.tsx";
import { mayOfferVoidDecision } from "./invoice-void-model.ts";
import { INVOICING_PATHS } from "./invoicing-paths.ts";
import { useInvoiceVoidDetail } from "./use-invoice-void-queries.ts";

export interface InvoiceVoidRequestDetailContainerProps {
  readonly requestId: string;
}

type Decision = "approve" | "reject";

/**
 * One void request with its decision. A pending request offers Approve and Reject, each an explicit dialog (approve is the F4 dialog that asks for the word),
 * only to a session with `invoicing:void` that is neither the account that made the request nor the one that issued the invoice. That is display only: the
 * server refuses both (403) and anyone without the permission, and the dialog says so. When the server confirms, the request is read again before the dialog
 * closes, and the person is told.
 */
export function InvoiceVoidRequestDetailContainer({ requestId }: InvoiceVoidRequestDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can, accountId } = usePermissions();
  const detail = useInvoiceVoidDetail(requestId);
  const [deciding, setDeciding] = useState<Decision>();
  const [notice, setNotice] = useState<ResourceNotice>();

  function stateOf(): InvoiceVoidRequestDetailState {
    if (detail.data !== undefined) {
      return {
        kind: "ready",
        request: detail.data,
        isRequester: accountId !== undefined && detail.data.requestedBy === accountId,
        isIssuer: accountId !== undefined && detail.data.issuedBy === accountId,
      };
    }
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("invoicing.voids.detail.notFoundTitle"), description: t("invoicing.voids.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("invoicing.voids.detail.forbiddenTitle"), description: t("invoicing.voids.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("invoicing.voids.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const request = state.kind === "ready" ? state.request : undefined;
  const mayDecide = request !== undefined && can("invoicing:void") && mayOfferVoidDecision(request, accountId);
  const open = (decision: Decision) => () => {
    setNotice(undefined);
    setDeciding(decision);
  };
  const decided = (key: "invoicing.voids.approve.approvedNotice" | "invoicing.voids.reject.rejectedNotice") => () => {
    setDeciding(undefined);
    setNotice({ tone: "success", message: t(key) });
  };

  return (
    <>
      <InvoiceVoidRequestDetailView
        state={state}
        backHref={INVOICING_PATHS.voidRequests}
        onBack={() => void navigate({ to: INVOICING_PATHS.voidRequests })}
        notice={notice}
        onApprove={mayDecide ? open("approve") : undefined}
        onReject={mayDecide ? open("reject") : undefined}
        onViewInvoice={(invoiceId) => void navigate({ to: invoicePath(invoiceId) })}
      />
      {request === undefined || deciding === undefined ? null : deciding === "approve" ? (
        <ApproveInvoiceVoidContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("invoicing.voids.approve.approvedNotice")}
        />
      ) : (
        <RejectInvoiceVoidContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("invoicing.voids.reject.rejectedNotice")}
        />
      )}
    </>
  );
}
