import { useNavigate, useRouter } from "@tanstack/react-router";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { toApiParams, toUrlSearch } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { CaiRangesView } from "./components/CaiRangesView.tsx";
import { caiRangePath, INVOICING_PATHS } from "./invoicing-paths.ts";
import type { CaiRangesSearch } from "./invoicing-search.ts";
import { useCaiRangeList } from "./use-invoicing-queries.ts";

export interface CaiRangesContainerProps {
  readonly search: CaiRangesSearch;
  readonly onSearchChange: SearchChange<CaiRangesSearch>;
}

/**
 * The CAI ranges: the list as the server serves it (filtered by status, ordered and paged there, with the consumption, the days and the level
 * it computed), a link from each row to its detail, and the way to the registration screen for whoever holds `invoicing:configure` (a link styled as
 * the button, to a page of its own that carries the search of the list, so that going back keeps the filter). The state of the
 * table lives in the address. There is no edit and no delete: what the SAR authorized is never changed.
 */
export function CaiRangesContainer({ search, onSearchChange }: CaiRangesContainerProps) {
  const { can } = usePermissions();
  const navigate = useNavigate();
  const router = useRouter();
  const list = useCaiRangeList(toApiParams(search));
  const registration = { to: INVOICING_PATHS.newCaiRange, search: toUrlSearch(search) as never };
  const open = can("invoicing:configure")
    ? () => {
        void navigate(registration);
      }
    : undefined;
  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.status !== undefined,
    cleared: { page: 1, pageSize: search.pageSize, sort: search.sort, status: undefined },
    onCreate: open,
    loadFailedKey: "invoicing.caiRanges.loadFailed",
    emptyKeys: {
      title: "invoicing.caiRanges.emptyTitle",
      description: "invoicing.caiRanges.emptyDescription",
      action: "invoicing.caiRanges.emptyAction",
    },
    defaultSort: { columnId: "issuanceDeadline", direction: "asc" },
  });

  return (
    <CaiRangesView
      rows={state.rows}
      table={state.table}
      pagination={state.pagination}
      filters={{
        status: {
          value: search.status ?? "",
          onChange: (status) => {
            onSearchChange({ ...search, status: status === "" ? undefined : (status as CaiRangesSearch["status"]), page: 1 }, { replace: true });
          },
        },
      }}
      hrefOf={(row) => caiRangePath(row.id)}
      onOpen={(row) => void navigate({ to: caiRangePath(row.id) })}
      onCreate={open}
      createHref={open === undefined ? undefined : router.buildLocation(registration).href}
    />
  );
}
