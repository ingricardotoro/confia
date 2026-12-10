import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { PaymentReversalDetailView, type PaymentReversalDetailState } from "./components/PaymentReversalDetailView.tsx";
import { PAYMENTS_PATHS, paymentPath } from "./payments-paths.ts";
import { ApprovePaymentReversalContainer, RejectPaymentReversalContainer } from "./ReversalDecisionContainers.tsx";
import { mayOfferReversalDecision } from "./reversal-model.ts";
import { usePaymentReversalDetail } from "./use-reversal-queries.ts";

export interface PaymentReversalDetailContainerProps {
  readonly requestId: string;
}

type Decision = "approve" | "reject";

/**
 * One reversal request with its decision. A pending request offers Approve and Reject, each an explicit dialog (approve is the F4 dialog that asks for the
 * word), only to a session with `payments:approve` that is not the account that made the request. That is display only: the server refuses the requester
 * (403 `self-approval-forbidden`) and anyone without the permission, and the dialog says so. When the server confirms, the request is read again before
 * the dialog closes, and the person is told.
 */
export function PaymentReversalDetailContainer({ requestId }: PaymentReversalDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can, accountId } = usePermissions();
  const detail = usePaymentReversalDetail(requestId);
  const [deciding, setDeciding] = useState<Decision>();
  const [notice, setNotice] = useState<ResourceNotice>();

  function stateOf(): PaymentReversalDetailState {
    if (detail.data !== undefined) {
      const isRequester = accountId !== undefined && detail.data.requestedBy === accountId;
      return { kind: "ready", request: detail.data, requester: isRequester ? t("payments.reversal.detail.requesterYou") : detail.data.requestedBy, isRequester };
    }
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("payments.reversal.detail.notFoundTitle"), description: t("payments.reversal.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("payments.reversal.detail.forbiddenTitle"), description: t("payments.reversal.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("payments.reversal.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const request = state.kind === "ready" ? state.request : undefined;
  const mayDecide = request !== undefined && can("payments:approve") && mayOfferReversalDecision(request, accountId);
  const open = (decision: Decision) => () => {
    setNotice(undefined);
    setDeciding(decision);
  };
  const decided = (key: "payments.reversal.approve.approvedNotice" | "payments.reversal.reject.rejectedNotice") => () => {
    setDeciding(undefined);
    setNotice({ tone: "success", message: t(key) });
  };

  return (
    <>
      <PaymentReversalDetailView
        state={state}
        backHref={PAYMENTS_PATHS.reversals}
        onBack={() => void navigate({ to: PAYMENTS_PATHS.reversals })}
        notice={notice}
        onApprove={mayDecide ? open("approve") : undefined}
        onReject={mayDecide ? open("reject") : undefined}
        onViewPayment={(paymentId) => void navigate({ to: paymentPath(paymentId) })}
      />
      {request === undefined || deciding === undefined ? null : deciding === "approve" ? (
        <ApprovePaymentReversalContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("payments.reversal.approve.approvedNotice")}
        />
      ) : (
        <RejectPaymentReversalContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("payments.reversal.reject.rejectedNotice")}
        />
      )}
    </>
  );
}
