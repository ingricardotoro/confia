import { useNavigate } from "@tanstack/react-router";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { ManualChargesView } from "./components/ManualChargesView.tsx";
import { CHARGES_PATHS, manualChargePath } from "./charges-paths.ts";
import { MANUAL_CHARGE_LIST_STATUSES, type ManualChargesSearch } from "./charges-search.ts";
import { useManualChargeList } from "./use-manual-charge-queries.ts";

export interface ManualChargesContainerProps {
  readonly search: ManualChargesSearch;
  readonly onSearchChange: SearchChange<ManualChargesSearch>;
}

/**
 * The inbox of manual charge requests. The status, the order and the page are in the address, so the view can be shared; the server pages, filters
 * and orders, and the browser never holds more than the page it shows. A row opens its detail, where a pending request is decided.
 */
export function ManualChargesContainer({ search, onSearchChange }: ManualChargesContainerProps) {
  const navigate = useNavigate();
  const { can } = usePermissions();
  const list = useManualChargeList(toApiParams(search));
  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.status !== undefined,
    cleared: { ...search, page: 1, status: undefined },
    // Requests are born in the charges of a student: that is the way forward for whoever may request.
    onCreate: can("charges:create") ? () => void navigate({ to: CHARGES_PATHS.studentCharges }) : undefined,
    loadFailedKey: "charges.manualCharge.list.loadFailed",
    emptyKeys: { title: "charges.manualCharge.list.emptyTitle", description: "charges.manualCharge.list.emptyDescription", action: "charges.manualCharge.list.emptyAction" },
    defaultSort: { columnId: "requestedAt", direction: "desc" },
  });

  return (
    <ManualChargesView
      filters={{
        status: {
          value: search.status ?? "",
          onChange: (status) => {
            onSearchChange({ ...search, page: 1, status: MANUAL_CHARGE_LIST_STATUSES.find((known) => known === status) }, { replace: true });
          },
        },
      }}
      rows={state.rows}
      table={state.table}
      pagination={state.pagination}
      hrefOf={(row) => manualChargePath(row.id)}
      onOpen={(row) => void navigate({ to: manualChargePath(row.id) })}
    />
  );
}
