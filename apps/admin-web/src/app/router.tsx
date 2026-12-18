import { createRootRoute, createRoute, createRouter, Outlet, type RouterHistory } from "@tanstack/react-router";
import { ACCESS_PATHS, createIdentityRoutes, leaveSecondFactorScreens, requireAuthentication } from "../features/identity/routes.tsx";
import type { AccessSession } from "../features/identity/session/index.ts";
import { AuthorizedSendProvider, type AuthorizedSend } from "../shared/api/authorized-send.tsx";
import type { RoutePermission } from "../shared/permissions/route-permissions.ts";
import { FEATURES } from "./features.ts";
import { LauncherContainer } from "./home/LauncherContainer.tsx";
import { MODULES } from "./navigation-modules.ts";
import { NotFoundContainer } from "./NotFoundContainer.tsx";
import { AppShellContainer } from "./shell/AppShellContainer.tsx";

export interface AppRouterOptions {
  readonly session: AccessSession;
  readonly history?: RouterHistory;
}

// Code based routes, no generated tree (AW16, design.md D5): the root here, the access routes in
// features/identity/routes.tsx, and every signed in page under one layout route that holds the shell
// and the session guard. The session is given, never imported, so a test builds its own.
export function createAppRouter({ session, history }: AppRouterOptions) {
  const rootRoute = createRootRoute({
    beforeLoad: ({ location }) => {
      leaveSecondFactorScreens(session, location.pathname);
    },
    component: Outlet,
    notFoundComponent: NotFoundContainer,
  });

  // One sender for the tab: it asks the session for a token on every request, so no screen ever holds one.
  const send: AuthorizedSend = (operation) => session.authorized(operation);
  // Home is not an entry: the launcher is the start page, and the bar reaches it with its own link.
  const entries = FEATURES.flatMap((feature) => [feature.navigation, ...(feature.moreNavigation ?? [])]);
  const guards: readonly RoutePermission[] = FEATURES.flatMap((feature) => feature.routePermissions ?? []);
  const shellRoute = createRoute({
    getParentRoute: () => rootRoute,
    id: "shell",
    beforeLoad: () => {
      requireAuthentication(session);
    },
    component: () => (
      <AuthorizedSendProvider send={send}>
        <AppShellContainer session={session} signInPath={ACCESS_PATHS.signIn} entries={entries} modules={MODULES} guards={guards} homePath={ACCESS_PATHS.home} />
      </AuthorizedSendProvider>
    ),
  });
  const homeRoute = createRoute({ getParentRoute: () => shellRoute, path: ACCESS_PATHS.home, component: () => <LauncherContainer modules={MODULES} entries={entries} /> });

  return createRouter({
    routeTree: rootRoute.addChildren([
      shellRoute.addChildren([homeRoute, ...FEATURES.flatMap((feature) => feature.createRoutes(shellRoute))]),
      ...createIdentityRoutes(rootRoute, session),
    ]),
    ...(history ? { history } : {}),
  });
}

export type AppRouter = ReturnType<typeof createAppRouter>;

declare module "@tanstack/react-router" {
  interface Register {
    router: AppRouter;
  }
}
