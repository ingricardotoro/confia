import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { CaiRangeFormContainer } from "./CaiRangeFormContainer.tsx";
import { CaiRangesView } from "./components/CaiRangesView.tsx";
import { caiRangePath } from "./invoicing-paths.ts";
import type { CaiRangesSearch } from "./invoicing-search.ts";
import { useCaiRangeList } from "./use-invoicing-queries.ts";

export interface CaiRangesContainerProps {
  readonly search: CaiRangesSearch;
  readonly onSearchChange: SearchChange<CaiRangesSearch>;
}

/**
 * The CAI ranges: the list as the server serves it (filtered by status, ordered and paged there, with the consumption, the days and the level
 * it computed), a link from each row to its detail, and the registration form in a dialog for whoever holds `invoicing:configure`. The state of the
 * table lives in the address. There is no edit and no delete: what the SAR authorized is never changed.
 */
export function CaiRangesContainer({ search, onSearchChange }: CaiRangesContainerProps) {
  const { t } = useAdminText();
  const { can } = usePermissions();
  const navigate = useNavigate();
  const list = useCaiRangeList(toApiParams(search));
  const [registering, setRegistering] = useState(false);
  const [notice, setNotice] = useState<ResourceNotice>();
  const open = can("invoicing:configure")
    ? () => {
        setNotice(undefined);
        setRegistering(true);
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
    <>
      <CaiRangesView
        rows={state.rows}
        table={state.table}
        pagination={state.pagination}
        notice={notice}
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
      />
      {registering ? (
        <CaiRangeFormContainer
          onRegistered={(range) => {
            setRegistering(false);
            setNotice({ tone: "success", message: t("invoicing.caiRanges.form.saved", { cai: range.cai }) });
          }}
          onClose={() => {
            setRegistering(false);
          }}
        />
      ) : null}
    </>
  );
}
