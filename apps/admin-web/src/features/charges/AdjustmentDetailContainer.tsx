import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { AdjustmentDetailView, type AdjustmentDetailState } from "./components/AdjustmentDetailView.tsx";
import { CHARGES_PATHS } from "./charges-paths.ts";
import { ApproveAdjustmentContainer, RejectAdjustmentContainer } from "./AdjustmentDecisionContainers.tsx";
import { mayOfferDecision } from "./adjustment-model.ts";
import { useAdjustmentDetail } from "./use-adjustment-queries.ts";

export interface AdjustmentDetailContainerProps {
  readonly requestId: string;
}

type Decision = "approve" | "reject";

/**
 * One adjustment request with its decision. A pending request offers Approve and Reject, each an explicit dialog, only to a session with `ledger:approve`
 * that is not the account that made the request. That is display only: the server refuses the requester (403 `self-approval-forbidden`) and anyone without
 * the permission, and the dialog says so. When the server confirms, the request is read again before the dialog closes, and the person is told.
 */
export function AdjustmentDetailContainer({ requestId }: AdjustmentDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can, accountId } = usePermissions();
  const detail = useAdjustmentDetail(requestId);
  const [deciding, setDeciding] = useState<Decision>();
  const [notice, setNotice] = useState<ResourceNotice>();

  function stateOf(): AdjustmentDetailState {
    if (detail.data !== undefined) {
      const isRequester = accountId !== undefined && detail.data.requestedBy === accountId;
      return { kind: "ready", request: detail.data, requester: isRequester ? t("charges.adjustment.detail.requesterYou") : detail.data.requestedBy, isRequester };
    }
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("charges.adjustment.detail.notFoundTitle"), description: t("charges.adjustment.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("charges.adjustment.detail.forbiddenTitle"), description: t("charges.adjustment.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("charges.adjustment.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const request = state.kind === "ready" ? state.request : undefined;
  const mayDecide = request !== undefined && can("ledger:approve") && mayOfferDecision(request, accountId);
  const open = (decision: Decision) => () => {
    setNotice(undefined);
    setDeciding(decision);
  };
  const decided = (key: "charges.adjustment.approve.approvedNotice" | "charges.adjustment.reject.rejectedNotice") => () => {
    setDeciding(undefined);
    setNotice({ tone: "success", message: t(key) });
  };

  return (
    <>
      <AdjustmentDetailView
        state={state}
        backHref={CHARGES_PATHS.adjustments}
        onBack={() => void navigate({ to: CHARGES_PATHS.adjustments })}
        notice={notice}
        onApprove={mayDecide ? open("approve") : undefined}
        onReject={mayDecide ? open("reject") : undefined}
        onViewStudentCharges={(studentId) => void navigate({ to: CHARGES_PATHS.studentCharges, search: { studentId } })}
      />
      {request === undefined || deciding === undefined ? null : deciding === "approve" ? (
        <ApproveAdjustmentContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("charges.adjustment.approve.approvedNotice")}
        />
      ) : (
        <RejectAdjustmentContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("charges.adjustment.reject.rejectedNotice")}
        />
      )}
    </>
  );
}
