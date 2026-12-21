import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { mayOfferActivation, mayOfferSuspension } from "./cai-range-model.ts";
import { ActivateCaiRangeContainer, SuspendCaiRangeContainer } from "./CaiRangeDecisionContainers.tsx";
import { CaiRangeDetailView, type CaiRangeDetailState } from "./components/CaiRangeDetailView.tsx";
import { INVOICING_PATHS } from "./invoicing-paths.ts";
import { useCaiRangeDetail } from "./use-invoicing-queries.ts";

export interface CaiRangeDetailContainerProps {
  readonly caiRangeId: string;
  /** The person arrives from the registration of this range: the detail says that it was registered, until the person does something else. */
  readonly registered?: boolean;
}

type Decision = "activate" | "suspend";

/**
 * One CAI range with its consumption. A pending range offers Activar (to whoever holds `invoicing:approve-configuration`, the Super
 * Administrator only, and did not register it) and Suspender (to whoever holds `invoicing:approve`); an active one offers Suspender, each an
 * explicit dialog. The interface hides what the person would be refused, but the server
 * decides: it refuses the registrant, anyone without the permission, and a range that is no longer in the state the screen showed. When the server
 * confirms, the range is read again before the dialog closes, and the person is told.
 */
export function CaiRangeDetailContainer({ caiRangeId, registered = false }: CaiRangeDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can, accountId } = usePermissions();
  const detail = useCaiRangeDetail(caiRangeId);
  const [deciding, setDeciding] = useState<Decision>();
  const [notice, setNotice] = useState<ResourceNotice>();
  // Read once, at arrival: the first decision of the person replaces it with its own notice.
  const [justRegistered, setJustRegistered] = useState(registered);

  function stateOf(): CaiRangeDetailState {
    if (detail.data !== undefined) return { kind: "ready", range: detail.data };
    if (detail.isError) {
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("invoicing.caiRanges.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const range = state.kind === "ready" ? state.range : undefined;
  const shown: ResourceNotice | undefined =
    notice ?? (justRegistered && range !== undefined ? { tone: "success", message: t("invoicing.caiRanges.form.saved", { cai: range.cai }) } : undefined);
  const mayActivate = can("invoicing:approve-configuration");
  const maySuspend = can("invoicing:approve");
  const open = (decision: Decision) => () => {
    setNotice(undefined);
    setJustRegistered(false);
    setDeciding(decision);
  };
  const close = () => {
    setDeciding(undefined);
  };
  const decided = (key: "invoicing.caiRanges.detail.activated" | "invoicing.caiRanges.detail.suspended") => () => {
    setDeciding(undefined);
    setJustRegistered(false);
    setNotice({ tone: "success", message: t(key, { cai: range?.cai ?? "" }) });
  };

  return (
    <>
      <CaiRangeDetailView
        state={state}
        notice={shown}
        backHref={INVOICING_PATHS.caiRanges}
        onBack={() => void navigate({ to: INVOICING_PATHS.caiRanges })}
        onActivate={range !== undefined && mayActivate && mayOfferActivation(range, accountId) ? open("activate") : undefined}
        onSuspend={range !== undefined && maySuspend && mayOfferSuspension(range) ? open("suspend") : undefined}
      />
      {range === undefined || deciding === undefined ? null : deciding === "activate" ? (
        <ActivateCaiRangeContainer range={range} onClose={close} onDecided={decided("invoicing.caiRanges.detail.activated")} />
      ) : (
        <SuspendCaiRangeContainer range={range} onClose={close} onDecided={decided("invoicing.caiRanges.detail.suspended")} />
      )}
    </>
  );
}
