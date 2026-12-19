import { Badge } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CaiAlertLevel, CaiRangeStatus } from "../../../shared/api/invoicing-operations.ts";

const WARNING = "border-(--alert-warning-border) bg-(--alert-warning-bg) text-(--alert-warning-fg)";
const DESTRUCTIVE = "border-(--alert-destructive-border) bg-(--alert-destructive-bg) text-(--alert-destructive-fg)";

type Size = "sm" | "md";

/**
 * The status of a range in text, with a dot as a second carrier: an active range is a filled green dot, a pending one a filled amber
 * dot, an expired one a filled red dot, and an exhausted or suspended one a hollow grey dot. The text always carries the meaning.
 */
export function CaiStatusBadge({ status, size = "sm" }: { readonly status: CaiRangeStatus; readonly size?: Size }) {
  const { t } = useAdminText();
  const label = t(`invoicing.caiRanges.statuses.${status}`);
  switch (status) {
    case "active":
      return (
        <Badge variant="success" dot="filled" size={size}>
          {label}
        </Badge>
      );
    case "pending":
      return (
        <Badge variant="outline" dot="filled" size={size} className={WARNING}>
          {label}
        </Badge>
      );
    case "expired":
      return (
        <Badge variant="outline" dot="filled" size={size} className={DESTRUCTIVE}>
          {label}
        </Badge>
      );
    case "exhausted":
    case "suspended":
      return (
        <Badge variant="neutral" dot="hollow" size={size}>
          {label}
        </Badge>
      );
  }
}

/**
 * The alert level the server computed, in text with a dot: no alert is a hollow dot, informative a filled blue one, a warning a filled amber
 * one and a critical alert a filled red one. The level is the server's; nothing here derives it from the consumption or the days.
 */
export function CaiAlertBadge({ level, size = "sm" }: { readonly level: CaiAlertLevel; readonly size?: Size }) {
  const { t } = useAdminText();
  const label = t(`invoicing.caiRanges.levels.${level}`);
  switch (level) {
    case "none":
      return (
        <Badge variant="neutral" dot="hollow" size={size}>
          {label}
        </Badge>
      );
    case "informative":
      return (
        <Badge variant="primary" dot="filled" size={size}>
          {label}
        </Badge>
      );
    case "warning":
      return (
        <Badge variant="outline" dot="filled" size={size} className={WARNING}>
          {label}
        </Badge>
      );
    case "critical":
      return (
        <Badge variant="outline" dot="filled" size={size} className={DESTRUCTIVE}>
          {label}
        </Badge>
      );
  }
}
