import { Badge } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { ManualChargeStatus } from "../charges-types.ts";

const WARNING = "border-(--alert-warning-border) bg-(--alert-warning-bg) text-(--alert-warning-fg)";

/**
 * The state of a manual charge request in text, with a dot as a second carrier: an approved request is a filled green dot, one waiting for its
 * decision a filled amber dot, and a rejected or expired one a hollow grey dot. The text is always the carrier of the meaning.
 */
export function ManualChargeStatusBadge({ status, size = "sm" }: { readonly status: ManualChargeStatus; readonly size?: "sm" | "md" }) {
  const { t } = useAdminText();
  const label = t(`charges.manualCharge.statuses.${status}`);
  if (status === "APPROVED") {
    return (
      <Badge variant="success" dot="filled" size={size}>
        {label}
      </Badge>
    );
  }
  if (status === "PENDING") {
    return (
      <Badge variant="outline" dot="filled" size={size} className={WARNING}>
        {label}
      </Badge>
    );
  }
  return (
    <Badge variant="neutral" dot="hollow" size={size}>
      {label}
    </Badge>
  );
}
