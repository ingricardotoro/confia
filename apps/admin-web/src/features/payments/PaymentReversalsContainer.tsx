import { useNavigate } from "@tanstack/react-router";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { PaymentReversalsView } from "./components/PaymentReversalsView.tsx";
import { PAYMENTS_PATHS, paymentReversalPath } from "./payments-paths.ts";
import { REVERSAL_LIST_STATUSES, type ReversalsSearch } from "./payments-search.ts";
import { usePaymentReversalList } from "./use-reversal-queries.ts";

export interface PaymentReversalsContainerProps {
  readonly search: ReversalsSearch;
  readonly onSearchChange: SearchChange<ReversalsSearch>;
}

/**
 * The inbox of reversal requests. The status, the order and the page are in the address, so the view can be shared; the server pages, filters and orders,
 * and the browser never holds more than the page it shows. A row opens its detail, where a pending request is decided.
 */
export function PaymentReversalsContainer({ search, onSearchChange }: PaymentReversalsContainerProps) {
  const navigate = useNavigate();
  const { can } = usePermissions();
  const list = usePaymentReversalList(toApiParams(search));
  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.status !== undefined,
    cleared: { ...search, page: 1, status: undefined },
    // Requests are born in the detail of a confirmed payment: that is the way forward for whoever may request.
    onCreate: can("payments:void") ? () => void navigate({ to: PAYMENTS_PATHS.list }) : undefined,
    loadFailedKey: "payments.reversal.list.loadFailed",
    emptyKeys: { title: "payments.reversal.list.emptyTitle", description: "payments.reversal.list.emptyDescription", action: "payments.reversal.list.emptyAction" },
    defaultSort: { columnId: "requestedAt", direction: "desc" },
  });

  return (
    <PaymentReversalsView
      filters={{
        status: {
          value: search.status ?? "",
          onChange: (status) => {
            onSearchChange({ ...search, page: 1, status: REVERSAL_LIST_STATUSES.find((known) => known === status) }, { replace: true });
          },
        },
      }}
      rows={state.rows}
      table={state.table}
      pagination={state.pagination}
      hrefOf={(row) => paymentReversalPath(row.id)}
      onOpen={(row) => void navigate({ to: paymentReversalPath(row.id) })}
    />
  );
}
