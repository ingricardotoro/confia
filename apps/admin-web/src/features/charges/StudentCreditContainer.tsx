import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { ApplyCreditContainer } from "./ApplyCreditContainer.tsx";
import { CreditHistoryContainer } from "./CreditHistoryContainer.tsx";
import type { CurrencyCredit } from "./charges-types.ts";
import { CreditPanelView, type CreditPanelState } from "./components/CreditPanelView.tsx";
import { useStudentCredit } from "./use-credit-queries.ts";

export interface StudentCreditContainerProps {
  readonly studentId: string;
  /** The page of the history, counted from 1, kept in the address of the statement. */
  readonly historyPage: number;
  readonly onHistoryPageChange: (page: number) => void;
}

/**
 * The credit of the student below their statement. Whoever can read payments sees the credit per currency and the history; only whoever also holds
 * `payments:create` is offered the action (the interface only hides: the server decides every request). The dialog restates the preview the server sent and
 * confirms with the `Idempotency-Key` of the person's intent. When the server confirms, the statement, the charges, the credit and the history are read again
 * by the write itself and a success message is announced in a live region.
 */
export function StudentCreditContainer({ studentId, historyPage, onHistoryPageChange }: StudentCreditContainerProps) {
  const { t } = useAdminText();
  const { can } = usePermissions();
  const mayRead = can("payments:read");
  const credit = useStudentCredit(studentId, mayRead);
  const [applying, setApplying] = useState<CurrencyCredit>();
  const [notice, setNotice] = useState<string>();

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

  return (
    <div className="flex flex-col gap-6">
      <CreditPanelView
        state={stateOf()}
        canApply={can("payments:create")}
        onRefresh={() => void credit.refetch()}
        notice={notice}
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
      <CreditHistoryContainer studentId={studentId} page={historyPage} onPageChange={onHistoryPageChange} />
    </div>
  );
}
