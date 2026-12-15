import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { ApplyCreditContainer } from "./ApplyCreditContainer.tsx";
import { CreditHistoryContainer } from "./CreditHistoryContainer.tsx";
import { CreditRefundRequestContainer } from "./CreditRefundRequestContainer.tsx";
import { CreditRefundsContainer } from "./CreditRefundsContainer.tsx";
import { CreditTransferRequestContainer } from "./CreditTransferRequestContainer.tsx";
import { CreditTransfersContainer } from "./CreditTransfersContainer.tsx";
import type { CreditSibling, CurrencyCredit } from "./charges-types.ts";
import { CreditPanelView, type CreditPanelState } from "./components/CreditPanelView.tsx";
import { useStudentCredit } from "./use-credit-queries.ts";
import { useCreditSiblings } from "./use-credit-transfer-queries.ts";

export interface StudentCreditContainerProps {
  readonly studentId: string;
  /** The page of the history, counted from 1, kept in the address of the statement. */
  readonly historyPage: number;
  readonly onHistoryPageChange: (page: number) => void;
  /** The page of the transfers of credit, counted from 1, kept in the address of the statement. */
  readonly transferPage: number;
  readonly onTransferPageChange: (page: number) => void;
  /** The page of the refunds of credit, counted from 1, kept in the address of the statement. */
  readonly refundPage: number;
  readonly onRefundPageChange: (page: number) => void;
}

/**
 * The credit of the student below their statement. Whoever can read payments sees the credit per currency and the history; only whoever also holds
 * `payments:create` is offered the action (the interface only hides: the server decides every request). The dialog restates the preview the server sent and
 * confirms with the `Idempotency-Key` of the person's intent. When the server confirms, the statement, the charges, the credit and the history are read again
 * by the write itself and a success message is announced in a live region.
 *
 * The transfer of credit to a sibling is offered to whoever holds `payments:void`, for a currency in which the server says some sibling owes; the requests (given
 * or received) are listed below with the decision for whoever holds `payments:approve` and did not make them.
 *
 * The refund of credit to a guardian is offered to whoever holds `payments:void`; the refunds are listed below with Approve and Reject (whoever holds
 * `payments:approve` and did not ask), Cancel (an approved one) and "Mark as delivered" (a cashier for cash, whoever registers payments for a transfer).
 */
export function StudentCreditContainer({ studentId, historyPage, onHistoryPageChange, transferPage, onTransferPageChange, refundPage, onRefundPageChange }: StudentCreditContainerProps) {
  const { t } = useAdminText();
  const { can } = usePermissions();
  const mayRead = can("payments:read");
  const credit = useStudentCredit(studentId, mayRead);
  const [applying, setApplying] = useState<CurrencyCredit>();
  const [notice, setNotice] = useState<string>();
  const mayTransfer = can("payments:void");
  const mayRefund = can("payments:void");
  const siblings = useCreditSiblings(studentId, mayRead && mayTransfer);
  const [transferring, setTransferring] = useState<{ readonly credit: CurrencyCredit; readonly siblings: readonly CreditSibling[] }>();
  const [transferNotice, setTransferNotice] = useState<string>();
  const [refunding, setRefunding] = useState<CurrencyCredit>();
  const [refundNotice, setRefundNotice] = useState<string>();

  /** The siblings that owe something in the currency, as the server listed them. */
  const owingIn = (currency: string): readonly CreditSibling[] =>
    (siblings.data?.siblings ?? []).filter((sibling) => sibling.debts.some((debt) => debt.currency === currency));

  if (!mayRead) return null;

  function stateOf(): CreditPanelState {
    const data = credit.data;
    if (data !== undefined) return data.credits.length === 0 ? { kind: "empty" } : { kind: "ready", credits: data.credits };
    if (credit.isError) {
      const failure = loadFailureOf(credit.error);
      return {
        kind: "error",
        title: t("charges.credit.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void credit.refetch(),
      };
    }
    return { kind: "loading" };
  }

  /** A failed read of the siblings is told with its trace id and a retry: without it the interface cannot know whether a transfer is possible. */
  function siblingsFailureOf(): { readonly description: string; readonly onRetry: () => void } | undefined {
    if (!mayTransfer || !siblings.isError) return undefined;
    const failure = loadFailureOf(siblings.error);
    return {
      description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
      onRetry: () => void siblings.refetch(),
    };
  }

  return (
    <div className="flex flex-col gap-6">
      <CreditPanelView
        state={stateOf()}
        canApply={can("payments:create")}
        onRefresh={() => void credit.refetch()}
        notice={notice}
        canTransfer={(currency) => mayTransfer && owingIn(currency).length > 0}
        siblingsFailure={siblingsFailureOf()}
        onTransfer={(currency) => {
          setTransferNotice(undefined);
          // As the dialog of the application, it keeps the credit and the siblings the person saw: the reads that follow a request must not change them under them.
          const chosen = credit.data?.credits.find((entry) => entry.currency === currency);
          if (chosen !== undefined) setTransferring({ credit: chosen, siblings: owingIn(currency) });
        }}
        canRefund={() => mayRefund}
        onRefund={(currency) => {
          setRefundNotice(undefined);
          // As the other dialogs, it keeps the credit the person saw: the reads that follow a request must not change it under them.
          setRefunding(credit.data?.credits.find((entry) => entry.currency === currency));
        }}
        onApply={(currency) => {
          setNotice(undefined);
          // The dialog keeps the preview the person saw: the reads that follow a confirmed application must not change it under them.
          setApplying(credit.data?.credits.find((entry) => entry.currency === currency));
        }}
      />
      {applying === undefined ? null : (
        <ApplyCreditContainer
          studentId={studentId}
          credit={applying}
          onClose={() => {
            setApplying(undefined);
          }}
          onApplied={() => {
            setApplying(undefined);
            setNotice(t("charges.credit.appliedNotice"));
          }}
        />
      )}
      {transferring === undefined ? null : (
        <CreditTransferRequestContainer
          studentId={studentId}
          credit={transferring.credit}
          siblings={transferring.siblings}
          onClose={() => {
            setTransferring(undefined);
          }}
          onRequested={() => {
            setTransferring(undefined);
            setTransferNotice(t("charges.transfer.request.requestedNotice"));
          }}
        />
      )}
      {refunding === undefined ? null : (
        <CreditRefundRequestContainer
          studentId={studentId}
          credit={refunding}
          onClose={() => {
            setRefunding(undefined);
          }}
          onRequested={() => {
            setRefunding(undefined);
            setRefundNotice(t("charges.refund.request.requestedNotice"));
          }}
        />
      )}
      <CreditHistoryContainer studentId={studentId} page={historyPage} onPageChange={onHistoryPageChange} />
      <CreditTransfersContainer studentId={studentId} page={transferPage} onPageChange={onTransferPageChange} notice={transferNotice} onNoticeChange={setTransferNotice} />
      <CreditRefundsContainer studentId={studentId} page={refundPage} onPageChange={onRefundPageChange} notice={refundNotice} onNoticeChange={setRefundNotice} />
    </div>
  );
}
