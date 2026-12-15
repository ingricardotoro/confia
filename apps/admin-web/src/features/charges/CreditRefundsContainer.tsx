import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import {
  ApproveCreditRefundContainer,
  CancelCreditRefundContainer,
  RejectCreditRefundContainer,
} from "./CreditRefundDecisionContainers.tsx";
import { DeliverCreditRefundByTransferContainer, DeliverCreditRefundInCashContainer } from "./CreditRefundDeliveryContainers.tsx";
import type { CreditRefund } from "./charges-types.ts";
import { CreditRefundsView, type CreditRefundsState } from "./components/CreditRefundsView.tsx";
import { mayOfferRefundCancel, mayOfferRefundDecision, mayOfferRefundDelivery } from "./credit-refund-model.ts";
import { useCreditRefunds } from "./use-credit-refund-queries.ts";

export interface CreditRefundsContainerProps {
  readonly studentId: string;
  /** Counted from 1, as the address holds it. */
  readonly page: number;
  readonly onPageChange: (page: number) => void;
  /** The success of a request the person just made, already translated; a write's own success replaces it. */
  readonly notice?: string | undefined;
  /** Tells the parent that the notice is out of date (a write was made). */
  readonly onNoticeChange: (notice: string | undefined) => void;
}

type Writing = { readonly kind: "approve" | "reject" | "cancel" | "deliver"; readonly refund: CreditRefund };

/**
 * The refunds of credit the student has, one page of the server's at a time. Whoever can read payments sees them; only whoever also holds `payments:approve`,
 * and did not make the request, is offered Approve and Reject, whoever holds `payments:approve` is offered Cancel on an approved one, and the delivery is offered
 * to a cashier (cash) or to whoever registers payments (transfer): the interface only hides, the server decides every request. Each write is a dialog that
 * restates the request and confirms with the `Idempotency-Key` of the person's intent. When the server confirms, what it changes is read again by the write
 * itself and a success message is announced in a live region.
 */
export function CreditRefundsContainer({ studentId, page, onPageChange, notice, onNoticeChange }: CreditRefundsContainerProps) {
  const { t } = useAdminText();
  const { can, accountId } = usePermissions();
  const refunds = useCreditRefunds(studentId, page - 1, true);
  const [writing, setWriting] = useState<Writing>();

  function stateOf(): CreditRefundsState {
    const data = refunds.data;
    if (data !== undefined) {
      return data.total === 0 && data.items.length === 0 ? { kind: "empty" } : { kind: "ready", page: data, busy: refunds.isPlaceholderData };
    }
    if (refunds.isError) {
      const failure = loadFailureOf(refunds.error);
      return {
        kind: "error",
        title: t("charges.refund.list.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void refunds.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const close = () => {
    setWriting(undefined);
  };
  const done = (message: string) => () => {
    setWriting(undefined);
    onNoticeChange(message);
  };
  const start = (kind: Writing["kind"]) => (refund: CreditRefund) => {
    onNoticeChange(undefined);
    setWriting({ kind, refund });
  };

  return (
    <>
      <CreditRefundsView
        state={stateOf()}
        canDecide={(refund) => can("payments:approve") && mayOfferRefundDecision(refund, accountId)}
        canCancel={(refund) => can("payments:approve") && mayOfferRefundCancel(refund)}
        canDeliver={(refund) => mayOfferRefundDelivery(refund, can)}
        notice={notice}
        onPageChange={(next) => {
          onPageChange(next + 1);
        }}
        onApprove={start("approve")}
        onReject={start("reject")}
        onCancel={start("cancel")}
        onDeliver={start("deliver")}
        onRefresh={() => void refunds.refetch()}
      />
      {writing?.kind === "approve" ? <ApproveCreditRefundContainer refund={writing.refund} onClose={close} onDecided={done(t("charges.refund.approve.approvedNotice"))} /> : null}
      {writing?.kind === "reject" ? <RejectCreditRefundContainer refund={writing.refund} onClose={close} onDecided={done(t("charges.refund.reject.rejectedNotice"))} /> : null}
      {writing?.kind === "cancel" ? <CancelCreditRefundContainer refund={writing.refund} onClose={close} onDecided={done(t("charges.refund.cancel.cancelledNotice"))} /> : null}
      {writing?.kind === "deliver" && writing.refund.method === "CASH" ? (
        <DeliverCreditRefundInCashContainer refund={writing.refund} onClose={close} onDecided={done(t("charges.refund.deliverCash.deliveredNotice"))} />
      ) : null}
      {writing?.kind === "deliver" && writing.refund.method === "BANK_TRANSFER" ? (
        <DeliverCreditRefundByTransferContainer refund={writing.refund} onClose={close} onDecided={done(t("charges.refund.deliverTransfer.deliveredNotice"))} />
      ) : null}
    </>
  );
}
