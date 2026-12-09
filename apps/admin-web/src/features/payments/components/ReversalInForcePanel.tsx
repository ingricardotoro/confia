import { Button } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { ReversalInForce } from "../payments-types.ts";
import { ReversalStatusBadge } from "./ReversalStatusBadge.tsx";

export interface ReversalInForcePanelProps {
  /** The request in force of the payment, as the detail of the payment carries it: pending or approved. */
  readonly reversal: ReversalInForce;
  /** Opens the request. Absent when the person cannot open it. */
  readonly onView?: (() => void) | undefined;
}

/** The request for the reversal of the payment that is in force: its state, when it was asked and when it expires, with the way to open it. */
export function ReversalInForcePanel({ reversal, onView }: ReversalInForcePanelProps) {
  const { t } = useAdminText();
  return (
    <>
      <h3 className="text-base font-semibold text-text-primary">{t("payments.detail.reversalHeading")}</h3>
      <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-1.5 text-sm">
        <dt className="text-text-secondary">{t("payments.detail.reversalFields.status")}</dt>
        <dd>
          <ReversalStatusBadge status={reversal.status} />
        </dd>
        <dt className="text-text-secondary">{t("payments.detail.reversalFields.requestedAt")}</dt>
        <dd>{formatInstant(reversal.requestedAt)}</dd>
        {reversal.status === "PENDING" ? (
          <>
            <dt className="text-text-secondary">{t("payments.detail.reversalFields.expiresAt")}</dt>
            <dd>{formatInstant(reversal.expiresAt)}</dd>
          </>
        ) : null}
      </dl>
      {onView === undefined ? null : (
        <div>
          <Button variant="secondary" size="sm" onClick={onView}>
            {t("payments.detail.viewReversal")}
          </Button>
        </div>
      )}
    </>
  );
}
