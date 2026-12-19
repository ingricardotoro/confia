import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CaiAlertLevel, CaiRange } from "../../../shared/api/invoicing-operations.ts";
import { formatCount } from "../format-count.ts";

/** The colour of the fill follows the alert level the server computed; the level is also written in its own column, so colour is never the only carrier. */
const FILL: Record<CaiAlertLevel, string> = {
  none: "[--fill:var(--badge-primary-fg)]",
  informative: "[--fill:var(--badge-primary-fg)]",
  warning: "[--fill:var(--alert-warning-fg)]",
  critical: "[--fill:var(--alert-destructive-fg)]",
};

export interface ConsumptionBarProps {
  readonly cai: string;
  readonly consumption: CaiRange["consumption"];
}

/**
 * How much of a range is used, as a native progress bar with its own name and a value text ("70.00 % consumido: 700 de 1,000 números"),
 * plus the percentage in writing. The percentage is the text the server sent: the bar reads it as the number it spells and nothing here
 * computes, rounds or compares a consumption. A native `progress` is drawn without an inline style, which the page policy forbids.
 */
export function ConsumptionBar({ cai, consumption }: ConsumptionBarProps) {
  const { t } = useAdminText();
  const { percentConsumed, consumed, total, alertLevel } = consumption;
  return (
    <div className="flex min-w-32 flex-col gap-1">
      <progress
        value={Number(percentConsumed)}
        max={100}
        aria-label={t("invoicing.caiRanges.consumptionLabel", { cai })}
        aria-valuetext={t("invoicing.caiRanges.consumptionValueText", { percent: percentConsumed, consumed: formatCount(consumed), total: formatCount(total) })}
        className={`h-2 w-full appearance-none overflow-hidden rounded-full border border-border-subtle bg-bg-surface [&::-webkit-progress-bar]:bg-bg-surface [&::-webkit-progress-value]:bg-(--fill) [&::-moz-progress-bar]:bg-(--fill) ${FILL[alertLevel]}`}
      />
      <span className="text-xs text-text-secondary tabular-nums">{t("invoicing.caiRanges.consumptionText", { percent: percentConsumed })}</span>
    </div>
  );
}
