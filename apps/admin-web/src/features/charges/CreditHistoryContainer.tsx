import { useAdminText } from "../../i18n/use-admin-text.ts";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { CreditHistoryView, type CreditHistoryState } from "./components/CreditHistoryView.tsx";
import { useCreditApplications } from "./use-credit-queries.ts";

export interface CreditHistoryContainerProps {
  readonly studentId: string;
  /** Counted from 1, as the address holds it. */
  readonly page: number;
  readonly onPageChange: (page: number) => void;
}

/** The history of the applications of credit of a student, one page of the server's at a time. Nothing is filtered or ordered in the browser. */
export function CreditHistoryContainer({ studentId, page, onPageChange }: CreditHistoryContainerProps) {
  const { t } = useAdminText();
  const applications = useCreditApplications(studentId, page - 1, true);

  function stateOf(): CreditHistoryState {
    const data = applications.data;
    if (data !== undefined) {
      return data.total === 0 && data.items.length === 0 ? { kind: "empty" } : { kind: "ready", page: data, busy: applications.isPlaceholderData };
    }
    if (applications.isError) {
      const failure = loadFailureOf(applications.error);
      return {
        kind: "error",
        title: t("charges.credit.history.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void applications.refetch(),
      };
    }
    return { kind: "loading" };
  }

  return (
    <CreditHistoryView
      state={stateOf()}
      onPageChange={(next) => {
        onPageChange(next + 1);
      }}
      onRefresh={() => void applications.refetch()}
    />
  );
}
