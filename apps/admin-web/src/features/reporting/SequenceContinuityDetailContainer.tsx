import { useNavigate } from "@tanstack/react-router";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { searchSortOf, tableSortOf, toApiParams } from "../../shared/resource-screen/list-search.ts";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { SequenceContinuityDetailView, type SequenceContinuityDetailState } from "./components/SequenceContinuityDetailView.tsx";
import { REPORTS_PATHS } from "./reporting-paths.ts";
import type { ContinuityRangeSearch } from "./reporting-search.ts";
import { useSequenceContinuityDetail } from "./use-sequence-continuity-queries.ts";

export interface SequenceContinuityDetailContainerProps {
  readonly rangeId: string;
  readonly search: ContinuityRangeSearch;
  readonly onSearchChange: SearchChange<ContinuityRangeSearch>;
}

/**
 * The continuity of one CAI range. The page and the order of the voided numbers are in the address; the server pages and orders them, and the figures stay on screen
 * while the next page arrives. A range that is not in the institution (404) and a missing permission (403) are told plainly, with the way back; any other failure
 * offers a retry. The permission is checked by the server: this screen asks and shows what it answers.
 */
export function SequenceContinuityDetailContainer({ rangeId, search, onSearchChange }: SequenceContinuityDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const detail = useSequenceContinuityDetail(rangeId, toApiParams(search));

  function stateOf(): SequenceContinuityDetailState {
    if (detail.data !== undefined) return { kind: "ready", detail: detail.data };
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("reports.sequenceContinuity.detail.notFoundTitle"), description: t("reports.sequenceContinuity.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("reports.sequenceContinuity.detail.forbiddenTitle"), description: t("reports.sequenceContinuity.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("reports.sequenceContinuity.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  return (
    <SequenceContinuityDetailView
      state={stateOf()}
      backHref={REPORTS_PATHS.sequenceContinuity}
      onBack={() => void navigate({ to: REPORTS_PATHS.sequenceContinuity })}
      voided={{
        table: {
          loading: false,
          empty: {
            title: t("reports.sequenceContinuity.detail.voidedEmptyTitle"),
            description: t("reports.sequenceContinuity.detail.voidedEmptyDescription"),
            action: { label: t("resource.refreshList"), onAction: () => void detail.refetch() },
          },
          sort: tableSortOf(search.sort) ?? { columnId: "sequenceNumber", direction: "asc" },
          onSortChange: (next) => {
            onSearchChange({ ...search, sort: searchSortOf(next), page: 1 });
          },
        },
        pagination: {
          page: search.page - 1,
          size: search.pageSize,
          total: detail.data?.voidedNumbers.total ?? 0,
          busy: detail.isFetching,
          onPageChange: (page) => {
            onSearchChange({ ...search, page: page + 1 });
          },
        },
      }}
    />
  );
}
