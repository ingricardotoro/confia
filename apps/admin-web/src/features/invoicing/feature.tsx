import { createRoute, redirect, stripSearchParams, useLocation, useNavigate, useParams, type AnyRoute } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { z } from "zod";
import type { FeatureModule } from "../../shared/navigation/navigation-entry.ts";
import { DEFAULT_PAGE_SIZE } from "../../shared/resource-screen/list-search.ts";
import { useListSearch } from "../../shared/resource-screen/use-list-search.ts";
import { CreditNoteDetailContainer } from "./CreditNoteDetailContainer.tsx";
import { InvoiceDetailContainer } from "./InvoiceDetailContainer.tsx";
import { CaiRangeDetailContainer } from "./CaiRangeDetailContainer.tsx";
import { CaiRangeRegistrationContainer } from "./CaiRangeRegistrationContainer.tsx";
import { CaiRangesContainer } from "./CaiRangesContainer.tsx";
import { InvoicingContainer } from "./InvoicingContainer.tsx";
import { InvoiceVoidRequestDetailContainer } from "./InvoiceVoidRequestDetailContainer.tsx";
import { InvoiceVoidRequestsContainer } from "./InvoiceVoidRequestsContainer.tsx";
import { CREDIT_NOTE_ISSUED_STATE, CREDIT_NOTES_PATH, creditNotePath, INVOICE_ISSUED_STATE, INVOICES_PATH, invoicePath } from "../../shared/navigation/invoice-paths.ts";
import { caiRangePath, INVOICING_PATH, INVOICING_PATHS } from "./invoicing-paths.ts";
import { caiRangesSearch, voidRequestsSearch, type CaiRangesSearch, type VoidRequestsSearch } from "./invoicing-search.ts";

export { INVOICING_PATH };

function CaiRangesRoute() {
  const [search, onSearchChange] = useListSearch<CaiRangesSearch>((raw) => caiRangesSearch.parse(raw));
  return <CaiRangesContainer search={search} onSearchChange={onSearchChange} />;
}

function VoidRequestsRoute() {
  const [search, onSearchChange] = useListSearch<VoidRequestsSearch>((raw) => voidRequestsSearch.parse(raw));
  return <InvoiceVoidRequestsContainer search={search} onSearchChange={onSearchChange} />;
}

function VoidRequestRoute() {
  const params: unknown = useParams({ strict: false });
  const { requestId } = z.object({ requestId: z.string().optional() }).parse(params);
  return requestId === undefined ? null : <InvoiceVoidRequestDetailContainer key={requestId} requestId={requestId} />;
}

function CaiRangeRegistrationRoute() {
  // The search of the list it came from, so that Cancelar and the way back return to the list with its filter.
  const [search] = useListSearch<CaiRangesSearch>((raw) => caiRangesSearch.parse(raw));
  return <CaiRangeRegistrationContainer search={search} />;
}

const registeredState = z.object({ caiRangeRegistered: z.literal(true).optional().catch(undefined) });

function CaiRangeDetailRoute() {
  const params: unknown = useParams({ strict: false });
  const { caiRangeId } = z.object({ caiRangeId: z.string().optional() }).parse(params);
  const navigate = useNavigate();
  const state: unknown = useLocation({ select: (location) => location.state });
  const arrived = registeredState.parse(state ?? {}).caiRangeRegistered === true;
  // The announcement belongs to the arrival: it is read once, and the entry of the history is replaced without it, so a reload does not repeat it.
  const [registered] = useState(arrived);
  useEffect(() => {
    if (arrived && caiRangeId !== undefined) void navigate({ to: caiRangePath(caiRangeId), replace: true });
  }, [arrived, caiRangeId, navigate]);
  return caiRangeId === undefined ? null : <CaiRangeDetailContainer key={caiRangeId} caiRangeId={caiRangeId} registered={registered} />;
}

const issuedState = z.object({ invoiceIssued: z.literal(true).optional().catch(undefined) });

function InvoiceDetailRoute() {
  const params: unknown = useParams({ strict: false });
  const { invoiceId } = z.object({ invoiceId: z.string().optional() }).parse(params);
  const navigate = useNavigate();
  const state: unknown = useLocation({ select: (location) => location.state });
  const arrived = issuedState.parse(state ?? {}).invoiceIssued === INVOICE_ISSUED_STATE.invoiceIssued;
  // The announcement belongs to the arrival: it is read once, and the entry of the history is replaced without it, so a reload does not repeat it.
  const [issued] = useState(arrived);
  useEffect(() => {
    if (arrived && invoiceId !== undefined) void navigate({ to: invoicePath(invoiceId), replace: true });
  }, [arrived, invoiceId, navigate]);
  return invoiceId === undefined ? null : <InvoiceDetailContainer key={invoiceId} invoiceId={invoiceId} issued={issued} />;
}

const creditNoteIssuedState = z.object({ creditNoteIssued: z.literal(true).optional().catch(undefined) });

function CreditNoteDetailRoute() {
  const params: unknown = useParams({ strict: false });
  const { creditNoteId } = z.object({ creditNoteId: z.string().optional() }).parse(params);
  const navigate = useNavigate();
  const state: unknown = useLocation({ select: (location) => location.state });
  const arrived = creditNoteIssuedState.parse(state ?? {}).creditNoteIssued === CREDIT_NOTE_ISSUED_STATE.creditNoteIssued;
  // The announcement belongs to the arrival: it is read once, and the entry of the history is replaced without it, so a reload does not repeat it.
  const [issued] = useState(arrived);
  useEffect(() => {
    if (arrived && creditNoteId !== undefined) void navigate({ to: creditNotePath(creditNoteId), replace: true });
  }, [arrived, creditNoteId, navigate]);
  return creditNoteId === undefined ? null : <CreditNoteDetailContainer key={creditNoteId} creditNoteId={creditNoteId} issued={issued} />;
}

/** The part of the address after the area, which is how a child route names itself. */
const below = (path: string): string => path.slice(INVOICING_PATH.length + 1);

/**
 * What the invoicing registers with the app: its entry in the side navigation (the settings module, as "Rangos CAI") and its routes, children of
 * the signed in shell and so already behind the session guard. `/invoicing` leads to the CAI ranges (the area has no page of its own); the list
 * validates its own search (page, size, order and status), which lives in the address, the registration (which carries that search, to return to the list
 * with its filter) and the detail of one range live below it. The registration needs `invoicing:configure`, declared as a route permission.
 */
export const invoicingFeature: FeatureModule = {
  navigation: { id: "invoicing-cai-ranges", labelKey: "navigation.invoicingCaiRanges", to: INVOICING_PATHS.caiRanges, permission: "invoicing:read" },
  // The inbox of requests to void an invoice has its entry too (the cash and payments module lists it): the same address parameters as the CAI ranges (status, order and page).
  moreNavigation: [{ id: "invoicing-void-requests", labelKey: "navigation.invoicingVoidRequests", to: INVOICING_PATHS.voidRequests, permission: "invoicing:read" }],
  // Reading the ranges needs `invoicing:read`; the registration screen below them needs `invoicing:configure` (the longer prefix wins).
  routePermissions: [
    { path: INVOICING_PATH, permission: "invoicing:read" },
    { path: INVOICING_PATHS.newCaiRange, permission: "invoicing:configure" },
  ],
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
        createRoute({
          getParentRoute: () => area,
          path: below(INVOICING_PATHS.newCaiRange),
          validateSearch: (raw: Record<string, unknown>) => caiRangesSearch.parse(raw),
          search,
          component: CaiRangeRegistrationRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(INVOICING_PATHS.caiRanges)}/$caiRangeId`, component: CaiRangeDetailRoute }),
        // An invoice is reached from the payment it was issued for (or by its address) and has no list of its own yet: the route is the detail alone.
        createRoute({ getParentRoute: () => area, path: `${below(INVOICES_PATH)}/$invoiceId`, component: InvoiceDetailRoute }),
        // A credit note is reached from the invoice it corrects (or by its address) and has no list of its own: the route is the detail alone.
        createRoute({ getParentRoute: () => area, path: `${below(CREDIT_NOTES_PATH)}/$creditNoteId`, component: CreditNoteDetailRoute }),
        // The inbox of requests to void an invoice, and the detail of one request, where a pending request is decided.
        createRoute({
          getParentRoute: () => area,
          path: below(INVOICING_PATHS.voidRequests),
          validateSearch: (raw: Record<string, unknown>) => voidRequestsSearch.parse(raw),
          search,
          component: VoidRequestsRoute,
        }),
        createRoute({ getParentRoute: () => area, path: `${below(INVOICING_PATHS.voidRequests)}/$requestId`, component: VoidRequestRoute }),
      ]),
    ];
  },
};
