import { Badge } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CreditRefundStatus } from "../charges-types.ts";

const WARNING = "border-(--alert-warning-border) bg-(--alert-warning-bg) text-(--alert-warning-fg)";

/**
 * The state of a refund in text, with a dot as a second carrier: a delivered one is a filled green dot, one that still waits (for its decision or for its
 * delivery) a filled amber dot, and a rejected, expired or cancelled one a hollow grey dot. The text is always the carrier of the meaning.
 */
export function RefundStatusBadge({ status, size = "sm" }: { readonly status: CreditRefundStatus; readonly size?: "sm" | "md" }) {
  const { t } = useAdminText();
  const label = t(`charges.refund.statuses.${status}`);
  if (status === "DELIVERED") {
    return (
      <Badge variant="success" dot="filled" size={size}>
        {label}
      </Badge>
    );
  }
  if (status === "PENDING" || status === "APPROVED") {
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
