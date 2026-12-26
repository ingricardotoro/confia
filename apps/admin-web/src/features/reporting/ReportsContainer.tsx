import { Outlet } from "@tanstack/react-router";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { PageContent } from "../../shared/layout/components/PageContent.tsx";

/** The reports area: the page heading and the report below. The report is the route's child, so the address names it and a link to it can be shared. */
export function ReportsContainer() {
  const { t } = useAdminText();
  return (
    <PageContent title={t("navigation.modules.reports")}>
      <Outlet />
    </PageContent>
  );
}
