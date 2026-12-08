import { useNavigate } from "@tanstack/react-router";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { AdjustmentsView } from "./components/AdjustmentsView.tsx";
import { CHARGES_PATHS, adjustmentPath } from "./charges-paths.ts";
import { ADJUSTMENT_LIST_STATUSES, type AdjustmentsSearch } from "./charges-search.ts";
import { useAdjustmentList } from "./use-adjustment-queries.ts";

export interface AdjustmentsContainerProps {
  readonly search: AdjustmentsSearch;
  readonly onSearchChange: SearchChange<AdjustmentsSearch>;
}

/**
 * The inbox of adjustment requests. The status, the order and the page are in the address, so the view can be shared; the server pages, filters and
 * orders, and the browser never holds more than the page it shows. A row opens its detail, where a pending request is decided.
 */
export function AdjustmentsContainer({ search, onSearchChange }: AdjustmentsContainerProps) {
  const navigate = useNavigate();
  const { can } = usePermissions();
  const list = useAdjustmentList(toApiParams(search));
  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.status !== undefined,
    cleared: { ...search, page: 1, status: undefined },
    // Requests are born in the charges of a student: that is the way forward for whoever may request.
    onCreate: can("charges:create") ? () => void navigate({ to: CHARGES_PATHS.studentCharges }) : undefined,
    loadFailedKey: "charges.adjustment.list.loadFailed",
    emptyKeys: { title: "charges.adjustment.list.emptyTitle", description: "charges.adjustment.list.emptyDescription", action: "charges.adjustment.list.emptyAction" },
    defaultSort: { columnId: "requestedAt", direction: "desc" },
  });

  return (
    <AdjustmentsView
      filters={{
        status: {
          value: search.status ?? "",
          onChange: (status) => {
            onSearchChange({ ...search, page: 1, status: ADJUSTMENT_LIST_STATUSES.find((known) => known === status) }, { replace: true });
          },
        },
      }}
      rows={state.rows}
      table={state.table}
      pagination={state.pagination}
      hrefOf={(row) => adjustmentPath(row.id)}
      onOpen={(row) => void navigate({ to: adjustmentPath(row.id) })}
    />
  );
}
