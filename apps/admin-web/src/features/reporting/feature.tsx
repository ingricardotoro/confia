import { createRoute, redirect, stripSearchParams, useParams, type AnyRoute } from "@tanstack/react-router";
import { z } from "zod";
import type { FeatureModule } from "../../shared/navigation/navigation-entry.ts";
import { DEFAULT_PAGE_SIZE } from "../../shared/resource-screen/list-search.ts";
import { useListSearch } from "../../shared/resource-screen/use-list-search.ts";
import { ReportsContainer } from "./ReportsContainer.tsx";
import { SequenceContinuityContainer } from "./SequenceContinuityContainer.tsx";
import { SequenceContinuityDetailContainer } from "./SequenceContinuityDetailContainer.tsx";
import { REPORTS_PATH, REPORTS_PATHS } from "./reporting-paths.ts";
import { continuityRangeSearch, continuitySearch, type ContinuityRangeSearch, type ContinuitySearch } from "./reporting-search.ts";

export { REPORTS_PATH };

function ContinuityRoute() {
  const [search, onSearchChange] = useListSearch<ContinuitySearch>((raw) => continuitySearch.parse(raw));
  return <SequenceContinuityContainer search={search} onSearchChange={onSearchChange} />;
}

function ContinuityRangeRoute() {
  const params: unknown = useParams({ strict: false });
  const { rangeId } = z.object({ rangeId: z.string().optional() }).parse(params);
  const [search, onSearchChange] = useListSearch<ContinuityRangeSearch>((raw) => continuityRangeSearch.parse(raw));
  return rangeId === undefined ? null : <SequenceContinuityDetailContainer key={rangeId} rangeId={rangeId} search={search} onSearchChange={onSearchChange} />;
}

/** The part of the address after the area, which is how a child route names itself. */
const below = (path: string): string => path.slice(REPORTS_PATH.length + 1);

/**
 * What the reports area registers with the app: its entry in the side navigation (the «Reportes» module, as «Continuidad de correlativos») and its routes,
 * children of the signed in shell and so already behind the session guard. `/reports` leads to its first report (the area has no page of its own); the list
 * validates its own search (page, size, order and the two filters), which lives in the address, and the detail of one range lives below it with the page and
 * the order of its voided numbers. The report needs `reporting:read` and `invoicing:export` together: the first is the route permission and the entry's own,
 * the second the entry's `alsoRequired` (the shell shows «Sin acceso» without it). That is display only: the server decides every request.
 */
export const reportingFeature: FeatureModule = {
  navigation: {
    id: "reports-sequence-continuity",
    labelKey: "navigation.reportsSequenceContinuity",
    to: REPORTS_PATHS.sequenceContinuity,
    permission: "reporting:read",
    alsoRequired: "invoicing:export",
  },
  routePermissions: [{ path: REPORTS_PATH, permission: "reporting:read" }],
  createRoutes: (parent: AnyRoute) => {
    const area = createRoute({ getParentRoute: () => parent, path: REPORTS_PATH, component: ReportsContainer });
    // A parameter that holds its default is not written in the address (docs/ui-ux/04, section 3.2, rule 1).
    const search = { middlewares: [stripSearchParams({ page: 1, pageSize: DEFAULT_PAGE_SIZE })] };
    return [
      area.addChildren([
        createRoute({
          getParentRoute: () => area,
          path: "/",
          beforeLoad: () => {
            // The area is only a container: its address leads to its first report.
            redirect({ to: REPORTS_PATHS.sequenceContinuity, replace: true, throw: true });
          },
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(REPORTS_PATHS.sequenceContinuity),
          validateSearch: (raw: Record<string, unknown>) => continuitySearch.parse(raw),
          search,
          component: ContinuityRoute,
        }),
        createRoute({
          getParentRoute: () => area,
          path: `${below(REPORTS_PATHS.sequenceContinuity)}/$rangeId`,
          validateSearch: (raw: Record<string, unknown>) => continuityRangeSearch.parse(raw),
          search,
          component: ContinuityRangeRoute,
        }),
      ]),
    ];
  },
};
