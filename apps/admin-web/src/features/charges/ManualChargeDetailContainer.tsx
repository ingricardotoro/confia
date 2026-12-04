import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { ManualChargeDetailView, type ManualChargeDetailState } from "./components/ManualChargeDetailView.tsx";
import { CHARGES_PATHS } from "./charges-paths.ts";
import { ApproveManualChargeContainer, RejectManualChargeContainer } from "./ManualChargeDecisionContainers.tsx";
import { mayOfferDecision } from "./manual-charge-model.ts";
import { useManualChargeDetail } from "./use-manual-charge-queries.ts";

export interface ManualChargeDetailContainerProps {
  readonly requestId: string;
}

type Decision = "approve" | "reject";

/**
 * One manual charge request with its decision. A pending request offers Approve and Reject, each an explicit dialog, only to a session with
 * `charges:approve` that is not the account that made the request. That is display only: the server refuses the requester (403
 * `self-approval-forbidden`) and anyone without the permission, and the dialog says so. When the server confirms, the request is read again before the
 * dialog closes, and the person is told.
 */
export function ManualChargeDetailContainer({ requestId }: ManualChargeDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can, accountId } = usePermissions();
  const detail = useManualChargeDetail(requestId);
  const [deciding, setDeciding] = useState<Decision>();
  const [notice, setNotice] = useState<ResourceNotice>();

  function stateOf(): ManualChargeDetailState {
    if (detail.data !== undefined) {
      const isRequester = accountId !== undefined && detail.data.requestedBy === accountId;
      return { kind: "ready", request: detail.data, requester: isRequester ? t("charges.manualCharge.detail.requesterYou") : detail.data.requestedBy, isRequester };
    }
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("charges.manualCharge.detail.notFoundTitle"), description: t("charges.manualCharge.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("charges.manualCharge.detail.forbiddenTitle"), description: t("charges.manualCharge.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("charges.manualCharge.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const request = state.kind === "ready" ? state.request : undefined;
  const mayDecide = request !== undefined && can("charges:approve") && mayOfferDecision(request, accountId);
  const open = (decision: Decision) => () => {
    setNotice(undefined);
    setDeciding(decision);
  };
  const decided = (key: "charges.manualCharge.approve.approvedNotice" | "charges.manualCharge.reject.rejectedNotice") => () => {
    setDeciding(undefined);
    setNotice({ tone: "success", message: t(key) });
  };

  return (
    <>
      <ManualChargeDetailView
        state={state}
        backHref={CHARGES_PATHS.manualCharges}
        onBack={() => void navigate({ to: CHARGES_PATHS.manualCharges })}
        notice={notice}
        onApprove={mayDecide ? open("approve") : undefined}
        onReject={mayDecide ? open("reject") : undefined}
        onViewStudentCharges={(studentId) => void navigate({ to: CHARGES_PATHS.studentCharges, search: { studentId } })}
      />
      {request === undefined || deciding === undefined ? null : deciding === "approve" ? (
        <ApproveManualChargeContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("charges.manualCharge.approve.approvedNotice")}
        />
      ) : (
        <RejectManualChargeContainer
          request={request}
          onClose={() => {
            setDeciding(undefined);
          }}
          onDecided={decided("charges.manualCharge.reject.rejectedNotice")}
        />
      )}
    </>
  );
}
