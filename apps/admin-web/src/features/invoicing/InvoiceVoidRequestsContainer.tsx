import { useNavigate } from "@tanstack/react-router";
import { PAYMENTS_PATH } from "../../shared/navigation/payment-paths.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { InvoiceVoidRequestsView } from "./components/InvoiceVoidRequestsView.tsx";
import { voidRequestPath } from "./invoicing-paths.ts";
import { INVOICE_VOID_LIST_STATUSES, type VoidRequestsSearch } from "./invoicing-search.ts";
import { useInvoiceVoidList } from "./use-invoice-void-queries.ts";

export interface InvoiceVoidRequestsContainerProps {
  readonly search: VoidRequestsSearch;
  readonly onSearchChange: SearchChange<VoidRequestsSearch>;
}

/**
 * The inbox of void requests. The status, the order and the page are in the address, so the view can be shared; the server pages, filters and orders, and the
 * browser never holds more than the page it shows. A row opens its detail, where a pending request is decided. Requests are born in the detail of an invoice,
 * which is reached from its payment: that is the way forward for whoever may ask.
 */
export function InvoiceVoidRequestsContainer({ search, onSearchChange }: InvoiceVoidRequestsContainerProps) {
  const navigate = useNavigate();
  const { can } = usePermissions();
  const list = useInvoiceVoidList(toApiParams(search));
  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.status !== undefined,
    cleared: { ...search, page: 1, status: undefined },
    onCreate: can("invoicing:request-void") || can("invoicing:void") ? () => void navigate({ to: PAYMENTS_PATH }) : undefined,
    loadFailedKey: "invoicing.voids.list.loadFailed",
    emptyKeys: { title: "invoicing.voids.list.emptyTitle", description: "invoicing.voids.list.emptyDescription", action: "invoicing.voids.list.emptyAction" },
    defaultSort: { columnId: "requestedAt", direction: "desc" },
  });

  return (
    <InvoiceVoidRequestsView
      filters={{
        status: {
          value: search.status ?? "",
          onChange: (status) => {
            onSearchChange({ ...search, page: 1, status: INVOICE_VOID_LIST_STATUSES.find((known) => known === status) }, { replace: true });
          },
        },
      }}
      rows={state.rows}
      table={state.table}
      pagination={state.pagination}
      hrefOf={(row) => voidRequestPath(row.id)}
      onOpen={(row) => void navigate({ to: voidRequestPath(row.id) })}
    />
  );
}
