import { useNavigate } from "@tanstack/react-router";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { SequenceContinuityView } from "./components/SequenceContinuityView.tsx";
import { sequenceContinuityRangePath } from "./reporting-paths.ts";
import { CONTINUITY_DOCUMENT_TYPES, CONTINUITY_RANGE_STATUSES, type ContinuitySearch } from "./reporting-search.ts";
import { useSequenceContinuityList } from "./use-sequence-continuity-queries.ts";

export interface SequenceContinuityContainerProps {
  readonly search: ContinuitySearch;
  readonly onSearchChange: SearchChange<ContinuitySearch>;
}

/**
 * The continuity of the fiscal correlatives, one row per CAI range. The document type, the status, the order and the page are in the address, so the view can be
 * shared; the server pages, filters and orders, and the browser never holds more than the page it shows. A row opens its detail. The report reads and nothing
 * more: there is nothing to create, so an empty list offers to read it again.
 */
export function SequenceContinuityContainer({ search, onSearchChange }: SequenceContinuityContainerProps) {
  const navigate = useNavigate();
  const list = useSequenceContinuityList(toApiParams(search));
  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.documentType !== undefined || search.status !== undefined,
    cleared: { page: 1, pageSize: search.pageSize, sort: search.sort, documentType: undefined, status: undefined },
    loadFailedKey: "reports.sequenceContinuity.loadFailed",
    emptyKeys: {
      title: "reports.sequenceContinuity.emptyTitle",
      description: "resource.emptyReadOnlyDescription",
      action: "resource.refreshList",
    },
    defaultSort: { columnId: "establishmentCode", direction: "asc" },
  });

  return (
    <SequenceContinuityView
      filters={{
        documentType: {
          value: search.documentType ?? "",
          onChange: (documentType) => {
            onSearchChange({ ...search, page: 1, documentType: CONTINUITY_DOCUMENT_TYPES.find((known) => known === documentType) }, { replace: true });
          },
        },
        status: {
          value: search.status ?? "",
          onChange: (status) => {
            onSearchChange({ ...search, page: 1, status: CONTINUITY_RANGE_STATUSES.find((known) => known === status) }, { replace: true });
          },
        },
      }}
      rows={state.rows}
      table={state.table}
      pagination={state.pagination}
      hrefOf={(row) => sequenceContinuityRangePath(row.id)}
      onOpen={(row) => void navigate({ to: sequenceContinuityRangePath(row.id) })}
    />
  );
}
