import type { CaiAlertLevel, CaiRange } from "../../shared/api/invoicing-operations.ts";

/**
 * Whether the interface offers "Activar": the range is pending and it was not this account that registered it. Display only: the
 * server refuses the registrant (403 `self-approval-forbidden`, in the use case and in the database) and decides every request
 * again. When the session does not say who the account is, the action is offered and the server answers, as the other approvals do.
 */
export const mayOfferActivation = (range: Pick<CaiRange, "status" | "registeredBy">, accountId: string | undefined): boolean =>
  range.status === "pending" && (accountId === undefined || range.registeredBy !== accountId);

/** Whether the interface offers "Suspender": a pending or an active range. There is no reactivation. */
export const mayOfferSuspension = (range: Pick<CaiRange, "status">): boolean => range.status === "pending" || range.status === "active";

/** The most the server takes of the reason of a suspension. */
export const SUSPENSION_REASON_MAX = 500;

/** Whether a level is an alert at all, so it is drawn with a dot as a second carrier besides its text. */
export const isAlert = (level: CaiAlertLevel): boolean => level !== "none";
