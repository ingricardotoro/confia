import { createRoute, redirect, stripSearchParams, useNavigate, useParams, useSearch, type AnyRoute } from "@tanstack/react-router";
import { z } from "zod";
import type { FeatureModule } from "../../shared/navigation/navigation-entry.ts";
import { DEFAULT_PAGE_SIZE } from "../../shared/resource-screen/list-search.ts";
import { useListSearch } from "../../shared/resource-screen/use-list-search.ts";
import { CHARGES_PATH, CHARGES_PATHS } from "./charges-paths.ts";
import {
  accrualRunSearch,
  adjustmentsSearch,
  accrualRunsSearch,
  accrualSearch,
  chargePlansSearch,
  integrityRunsSearch,
  manualChargesSearch,
  statementSearch,
  studentChargesSearch,
  type AccrualRunSearch,
  type AccrualRunsSearch,
  type AccrualSearch,
  type AdjustmentsSearch,
  type ChargePlansSearch,
  type IntegrityRunsSearch,
  type ManualChargesSearch,
  type StatementSearch,
  type StudentChargesSearch,
} from "./charges-search.ts";
import { AccrualContainer } from "./AccrualContainer.tsx";
import { AdjustmentDetailContainer } from "./AdjustmentDetailContainer.tsx";
import { AdjustmentsContainer } from "./AdjustmentsContainer.tsx";
import { AccrualRunDetailContainer } from "./AccrualRunDetailContainer.tsx";
import { AccrualRunsContainer } from "./AccrualRunsContainer.tsx";
import { ChargePlanDetailContainer } from "./ChargePlanDetailContainer.tsx";
import { ChargePlansContainer } from "./ChargePlansContainer.tsx";
import { ChargesContainer } from "./ChargesContainer.tsx";
import { IntegrityRunDetailContainer } from "./IntegrityRunDetailContainer.tsx";
import { IntegrityRunsContainer } from "./IntegrityRunsContainer.tsx";
import { ManualChargeDetailContainer } from "./ManualChargeDetailContainer.tsx";
import { ManualChargesContainer } from "./ManualChargesContainer.tsx";
import { StatementContainer } from "./StatementContainer.tsx";
import { StudentChargesContainer } from "./StudentChargesContainer.tsx";

export { CHARGES_PATH };

function ChargePlansRoute() {
  const [search, onSearchChange] = useListSearch<ChargePlansSearch>((raw) => chargePlansSearch.parse(raw));
  return <ChargePlansContainer search={search} onSearchChange={onSearchChange} />;
}

function ChargePlanDetailRoute() {
  const params: unknown = useParams({ strict: false });
  const { planId } = z.object({ planId: z.string().optional() }).parse(params);
  return planId === undefined ? null : <ChargePlanDetailContainer planId={planId} />;
}

function AccrualRoute() {
  const raw: unknown = useSearch({ strict: false });
  const navigate = useNavigate();
  const search = accrualSearch.parse(raw);
  return (
    <AccrualContainer
      search={search}
      onSearchChange={(next: AccrualSearch) => {
        // The choice is in the address, so it is shareable; a part that is not chosen is not written.
        void navigate({ search: Object.fromEntries(Object.entries(next).filter(([, value]) => value !== undefined)) as never, replace: true });
      }}
    />
  );
}

function StatementRoute() {
  const raw: unknown = useSearch({ strict: false });
  const navigate = useNavigate();
  const search = statementSearch.parse(raw);
  return (
    <StatementContainer
      search={search}
      onSearchChange={(next: StatementSearch) => {
        // The choice is in the address, so it is shareable; a part that is not chosen is not written, and the first page is the default.
        const written = Object.entries(next).filter(([key, value]) => value !== undefined && !((key === "page" || key === "creditPage" || key === "transferPage" || key === "refundPage") && value === 1));
        void navigate({ search: Object.fromEntries(written) as never, replace: true });
      }}
    />
  );
}

function AccrualRunsRoute() {
  const [search, onSearchChange] = useListSearch<AccrualRunsSearch>((raw) => accrualRunsSearch.parse(raw));
  return <AccrualRunsContainer search={search} onSearchChange={onSearchChange} />;
}

function AccrualRunRoute() {
  const params: unknown = useParams({ strict: false });
  const { runId } = z.object({ runId: z.string().optional() }).parse(params);
  const [search, onSearchChange] = useListSearch<AccrualRunSearch>((raw) => accrualRunSearch.parse(raw));
  return runId === undefined ? null : <AccrualRunDetailContainer runId={runId} search={search} onSearchChange={onSearchChange} />;
}

function StudentChargesRoute() {
  const [search, onSearchChange] = useListSearch<StudentChargesSearch>((raw) => studentChargesSearch.parse(raw));
  return <StudentChargesContainer search={search} onSearchChange={onSearchChange} />;
}

function IntegrityRunsRoute() {
  const [search, onSearchChange] = useListSearch<IntegrityRunsSearch>((raw) => integrityRunsSearch.parse(raw));
  return <IntegrityRunsContainer search={search} onSearchChange={onSearchChange} />;
}

function ManualChargesRoute() {
  const [search, onSearchChange] = useListSearch<ManualChargesSearch>((raw) => manualChargesSearch.parse(raw));
  return <ManualChargesContainer search={search} onSearchChange={onSearchChange} />;
}

function ManualChargeRoute() {
  const params: unknown = useParams({ strict: false });
  const { requestId } = z.object({ requestId: z.string().optional() }).parse(params);
  return requestId === undefined ? null : <ManualChargeDetailContainer requestId={requestId} />;
}

function AdjustmentsRoute() {
  const [search, onSearchChange] = useListSearch<AdjustmentsSearch>((raw) => adjustmentsSearch.parse(raw));
  return <AdjustmentsContainer search={search} onSearchChange={onSearchChange} />;
}

function AdjustmentRoute() {
  const params: unknown = useParams({ strict: false });
  const { requestId } = z.object({ requestId: z.string().optional() }).parse(params);
  return requestId === undefined ? null : <AdjustmentDetailContainer requestId={requestId} />;
}

function IntegrityRunRoute() {
  const params: unknown = useParams({ strict: false });
  const { runId } = z.object({ runId: z.string().optional() }).parse(params);
  return runId === undefined ? null : <IntegrityRunDetailContainer runId={runId} />;
}

/** The part of the address after the area, which is how a child route names itself. */
const below = (path: string): string => path.slice(CHARGES_PATH.length + 1);

/**
 * What the charges register with the app: their entry in the side navigation and their routes, children of the signed in
 * shell and so already behind the session guard. `/charges` leads to the plans (the area has no page of its own); the
 * plans list validates its own search (page, size, order and filters), which lives in the address, and the detail of one plan lives below it.
 * The generation of charges has its own entry beside it: its page (the plan and the period in the address), the list of runs and one run below it.
 * The statement of account of a student has an entry of its own too: its page keeps the student, the currency, the period and the page in the address.
 * So do the charges of a student (the student, the status, the period, the order and the page in the address, and the void of a charge) and the integrity check
 * (the nightly runs and one run below it). The inbox of manual charge requests has its entry too: the list (status, order and page in the address) and one request below it,
 * which a person with `charges:approve` who did not make it approves or rejects. The inbox of adjustment requests has its entry too (the same address
 * parameters, and the detail below it), where a person with `ledger:approve` who did not make the request approves or rejects it.
 */
export const chargesFeature: FeatureModule = {
  navigation: { id: "charges", labelKey: "navigation.charges", to: CHARGES_PATHS.plans, group: "finance", permission: "charges:read" },
  moreNavigation: [
    { id: "charges-accrual", labelKey: "navigation.accrual", to: CHARGES_PATHS.accrual, group: "finance", permission: "charges:create" },
    { id: "charges-statement", labelKey: "navigation.statement", to: CHARGES_PATHS.statement, group: "finance", permission: "charges:read" },
    { id: "charges-student-charges", labelKey: "navigation.studentCharges", to: CHARGES_PATHS.studentCharges, group: "finance", permission: "charges:read" },
    { id: "charges-integrity", labelKey: "navigation.integrity", to: CHARGES_PATHS.integrity, group: "finance", permission: "charges:read" },
    { id: "charges-manual", labelKey: "navigation.manualCharges", to: CHARGES_PATHS.manualCharges, group: "finance", permission: "charges:read" },
    { id: "charges-adjustments", labelKey: "navigation.adjustments", to: CHARGES_PATHS.adjustments, group: "finance", permission: "charges:read" },
  ],
  // The page that generates charges previews and runs them (charges:create); the list of runs below it only reads.
  routePermissions: [
    { path: CHARGES_PATH, permission: "charges:read" },
    { path: CHARGES_PATHS.accrual, permission: "charges:create" },
    { path: CHARGES_PATHS.accrualRuns, permission: "charges:read" },
  ],
  createRoutes: (parent: AnyRoute) => {
    const area = createRoute({ getParentRoute: () => parent, path: CHARGES_PATH, component: ChargesContainer });
    // A parameter that holds its default is not written in the address (docs/ui-ux/04, section 3.2, rule 1).
    const search = { middlewares: [stripSearchParams({ page: 1, pageSize: DEFAULT_PAGE_SIZE })] };
    return [
      area.addChildren([
        createRoute({
          getParentRoute: () => area,
          path: "/",
          beforeLoad: () => {
            // The area is only a container: its address leads to its first view.
            redirect({ to: CHARGES_PATHS.plans, replace: true, throw: true });
          },
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.plans),
          validateSearch: (raw: Record<string, unknown>) => chargePlansSearch.parse(raw),
          search,
          component: ChargePlansRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(CHARGES_PATHS.plans)}/$planId`, component: ChargePlanDetailRoute }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.accrual),
          validateSearch: (raw: Record<string, unknown>) => accrualSearch.parse(raw),
          component: AccrualRoute,
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.statement),
          validateSearch: (raw: Record<string, unknown>) => statementSearch.parse(raw),
          component: StatementRoute,
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.accrualRuns),
          validateSearch: (raw: Record<string, unknown>) => accrualRunsSearch.parse(raw),
          search,
          component: AccrualRunsRoute,
        }),
        createRoute({
          getParentRoute: () => area,
          path: `${below(CHARGES_PATHS.accrualRuns)}/$runId`,
          validateSearch: (raw: Record<string, unknown>) => accrualRunSearch.parse(raw),
          search,
          component: AccrualRunRoute,
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.studentCharges),
          validateSearch: (raw: Record<string, unknown>) => studentChargesSearch.parse(raw),
          search,
          component: StudentChargesRoute,
        }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.integrity),
          validateSearch: (raw: Record<string, unknown>) => integrityRunsSearch.parse(raw),
          search,
          component: IntegrityRunsRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(CHARGES_PATHS.integrity)}/$runId`, component: IntegrityRunRoute }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.manualCharges),
          validateSearch: (raw: Record<string, unknown>) => manualChargesSearch.parse(raw),
          search,
          component: ManualChargesRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(CHARGES_PATHS.manualCharges)}/$requestId`, component: ManualChargeRoute }),
        createRoute({
          getParentRoute: () => area,
          path: below(CHARGES_PATHS.adjustments),
          validateSearch: (raw: Record<string, unknown>) => adjustmentsSearch.parse(raw),
          search,
          component: AdjustmentsRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(CHARGES_PATHS.adjustments)}/$requestId`, component: AdjustmentRoute }),
      ]),
    ];
  },
};
