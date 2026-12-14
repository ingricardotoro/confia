import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { ApproveCreditTransferContainer, RejectCreditTransferContainer } from "./CreditTransferDecisionContainers.tsx";
import type { CreditTransfer } from "./charges-types.ts";
import { CreditTransfersView, type CreditTransfersState } from "./components/CreditTransfersView.tsx";
import { mayOfferTransferDecision } from "./credit-transfer-model.ts";
import { useCreditTransfers } from "./use-credit-transfer-queries.ts";

export interface CreditTransfersContainerProps {
  readonly studentId: string;
  /** Counted from 1, as the address holds it. */
  readonly page: number;
  readonly onPageChange: (page: number) => void;
  /** The success of a request the person just made, already translated; a decision's own success replaces it. */
  readonly notice?: string | undefined;
  /** Tells the parent that the notice is out of date (a decision was made). */
  readonly onNoticeChange: (notice: string | undefined) => void;
}

/**
 * The transfers of credit the student gives or receives, one page of the server's at a time. Whoever can read payments sees them; only whoever also holds
 * `payments:approve`, and did not make the request, is offered Approve and Reject (the interface only hides: the server decides every request). Each
 * decision is a dialog that restates the request and confirms with the `Idempotency-Key` of the person's intent. When the server confirms, what it changes is
 * read again by the write itself and a success message is announced in a live region.
 */
export function CreditTransfersContainer({ studentId, page, onPageChange, notice, onNoticeChange }: CreditTransfersContainerProps) {
  const { t } = useAdminText();
  const { can, accountId } = usePermissions();
  const transfers = useCreditTransfers(studentId, page - 1, true);
  const [deciding, setDeciding] = useState<{ readonly kind: "approve" | "reject"; readonly request: CreditTransfer }>();

  function stateOf(): CreditTransfersState {
    const data = transfers.data;
    if (data !== undefined) {
      return data.total === 0 && data.items.length === 0 ? { kind: "empty" } : { kind: "ready", page: data, busy: transfers.isPlaceholderData };
    }
    if (transfers.isError) {
      const failure = loadFailureOf(transfers.error);
      return {
        kind: "error",
        title: t("charges.transfer.list.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void transfers.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const close = () => {
    setDeciding(undefined);
  };
  const decided = (message: string) => () => {
    setDeciding(undefined);
    onNoticeChange(message);
  };

  return (
    <>
      <CreditTransfersView
        state={stateOf()}
        canDecide={(request) => can("payments:approve") && mayOfferTransferDecision(request, accountId)}
        notice={notice}
        onPageChange={(next) => {
          onPageChange(next + 1);
        }}
        onApprove={(request) => {
          onNoticeChange(undefined);
          setDeciding({ kind: "approve", request });
        }}
        onReject={(request) => {
          onNoticeChange(undefined);
          setDeciding({ kind: "reject", request });
        }}
        onRefresh={() => void transfers.refetch()}
      />
      {deciding?.kind === "approve" ? (
        <ApproveCreditTransferContainer request={deciding.request} onClose={close} onDecided={decided(t("charges.transfer.approve.approvedNotice"))} />
      ) : null}
      {deciding?.kind === "reject" ? (
        <RejectCreditTransferContainer request={deciding.request} onClose={close} onDecided={decided(t("charges.transfer.reject.rejectedNotice"))} />
      ) : null}
    </>
  );
}
