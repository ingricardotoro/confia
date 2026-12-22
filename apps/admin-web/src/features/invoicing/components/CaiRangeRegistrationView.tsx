import { PageHeader } from "@confia/ui";
import type { ReactNode } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { BackLink } from "../../../shared/layout/components/BackLink.tsx";

export interface CaiRangeRegistrationViewProps {
  /** The address of the list, with the filter it had. */
  readonly backHref: string;
  readonly onBack: () => void;
  /** The form. */
  readonly children: ReactNode;
}

/**
 * The registration of a CAI range as a screen of its own: the heading of the view (the level 1 is the area's), the way back to the list and the form
 * in the width of a page. It is a page and not a panel because the form has eight fields with their rules and notes, and a panel gave them too little room.
 */
export function CaiRangeRegistrationView({ backHref, onBack, children }: CaiRangeRegistrationViewProps) {
  const { t } = useAdminText();

  return (
    <section aria-labelledby="cai-range-registration-heading" className="flex flex-col gap-3">
      <PageHeader
        title={t("invoicing.caiRanges.form.createTitle")}
        description={t("invoicing.caiRanges.form.createDescription")}
        headingLevel={2}
        headingId="cai-range-registration-heading"
        breadcrumb={<BackLink href={backHref} label={t("invoicing.caiRanges.detail.back")} onBack={onBack} />}
      />
      <div className="max-w-4xl">{children}</div>
    </section>
  );
}
