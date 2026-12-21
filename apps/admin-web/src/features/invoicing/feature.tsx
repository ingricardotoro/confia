import { createRoute, redirect, stripSearchParams, useParams, type AnyRoute } from "@tanstack/react-router";
import { z } from "zod";
import type { FeatureModule } from "../../shared/navigation/navigation-entry.ts";
import { DEFAULT_PAGE_SIZE } from "../../shared/resource-screen/list-search.ts";
import { useListSearch } from "../../shared/resource-screen/use-list-search.ts";
import { CaiRangeDetailContainer } from "./CaiRangeDetailContainer.tsx";
import { CaiRangesContainer } from "./CaiRangesContainer.tsx";
import { InvoicingContainer } from "./InvoicingContainer.tsx";
import { INVOICING_PATH, INVOICING_PATHS } from "./invoicing-paths.ts";
import { caiRangesSearch, type CaiRangesSearch } from "./invoicing-search.ts";

export { INVOICING_PATH };

function CaiRangesRoute() {
  const [search, onSearchChange] = useListSearch<CaiRangesSearch>((raw) => caiRangesSearch.parse(raw));
  return <CaiRangesContainer search={search} onSearchChange={onSearchChange} />;
}

function CaiRangeDetailRoute() {
  const params: unknown = useParams({ strict: false });
  const { caiRangeId } = z.object({ caiRangeId: z.string().optional() }).parse(params);
  return caiRangeId === undefined ? null : <CaiRangeDetailContainer caiRangeId={caiRangeId} />;
}

/** The part of the address after the area, which is how a child route names itself. */
const below = (path: string): string => path.slice(INVOICING_PATH.length + 1);

/**
 * What the invoicing registers with the app: its entry in the side navigation (the settings module, as "Rangos CAI") and its routes, children of
 * the signed in shell and so already behind the session guard. `/invoicing` leads to the CAI ranges (the area has no page of its own); the list
 * validates its own search (page, size, order and status), which lives in the address, and the detail of one range lives below it.
 */
export const invoicingFeature: FeatureModule = {
  navigation: { id: "invoicing-cai-ranges", labelKey: "navigation.invoicingCaiRanges", to: INVOICING_PATHS.caiRanges, permission: "invoicing:read" },
  routePermissions: [{ path: INVOICING_PATH, permission: "invoicing:read" }],
  createRoutes: (parent: AnyRoute) => {
    const area = createRoute({ getParentRoute: () => parent, path: INVOICING_PATH, component: InvoicingContainer });
    // A parameter that holds its default is not written in the address (docs/ui-ux/04, section 3.2, rule 1).
    const search = { middlewares: [stripSearchParams({ page: 1, pageSize: DEFAULT_PAGE_SIZE })] };
    return [
      area.addChildren([
        createRoute({
          getParentRoute: () => area,
          path: "/",
          beforeLoad: () => {
            // The area is only a container: its address leads to its first view.
            redirect({ to: INVOICING_PATHS.caiRanges, replace: true, throw: true });
          },
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(INVOICING_PATHS.caiRanges),
          validateSearch: (raw: Record<string, unknown>) => caiRangesSearch.parse(raw),
          search,
          component: CaiRangesRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(INVOICING_PATHS.caiRanges)}/$caiRangeId`, component: CaiRangeDetailRoute }),
      ]),
    ];
  },
};
