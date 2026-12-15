import { z } from "zod";
import { optionalId, page, pageSize, sortOf } from "../../shared/resource-screen/list-search.ts";

/** The scopes of a plan, from the widest to the narrowest. */
export const CHARGE_PLAN_SCOPES = ["MODALITY", "GRADE", "SECTION"] as const;
/** The states of a plan, in the order it goes through them. */
export const CHARGE_PLAN_STATUSES = ["DRAFT", "ACTIVE", "ARCHIVED"] as const;
/** How often a plan accrues, from the most frequent. */
export const CHARGE_PLAN_FREQUENCIES = ["MONTHLY", "BIMONTHLY", "ANNUAL", "ONE_TIME"] as const;

/**
 * The search of the plans: the common parameters, the three filters the API takes (academic year, scope and status)
 * and the sort fields it accepts. A parameter that does not hold is dropped, so a bad URL never breaks the screen.
 */
export const chargePlansSearch = z.object({
  page,
  pageSize,
  sort: sortOf(["name", "createdAt"]),
  academicYearId: optionalId,
  targetScope: z.enum(CHARGE_PLAN_SCOPES).optional().catch(undefined),
  status: z.enum(CHARGE_PLAN_STATUSES).optional().catch(undefined),
});

export type ChargePlansSearch = z.infer<typeof chargePlansSearch>;

const ISO_DAY = /^\d{4}-\d{2}-\d{2}$/;

/** The plan and the period of the generation page, so a link opens it already pointed at what to generate. */
export const accrualSearch = z.object({
  planId: optionalId,
  periodStart: z.string().regex(ISO_DAY).optional().catch(undefined),
});

export type AccrualSearch = z.infer<typeof accrualSearch>;

/** The runs list: the common paging and the one filter the API takes, the plan. The API orders runs by itself, newest first. */
export const accrualRunsSearch = z.object({
  page,
  pageSize,
  planId: optionalId,
});

export type AccrualRunsSearch = z.infer<typeof accrualRunsSearch>;

/** The states a charge is listed in, as the server derives them. */
export const STUDENT_CHARGE_STATUSES = ["ACTIVE", "VOIDED"] as const;

/**
 * The charges of a student: the student (so a link from another screen opens it already pointed at one), the common paging, the
 * order the API accepts (the period, the due date or the total) and its two filters, the status and the first day of the period.
 * A part that does not hold is dropped, so a bad address never breaks the screen.
 */
export const studentChargesSearch = z.object({
  studentId: optionalId,
  page,
  pageSize,
  sort: sortOf(["periodStart", "dueOn", "total"]),
  status: z.enum(STUDENT_CHARGE_STATUSES).optional().catch(undefined),
  periodFrom: z.string().regex(ISO_DAY).optional().catch(undefined),
  periodTo: z.string().regex(ISO_DAY).optional().catch(undefined),
});

export type StudentChargesSearch = z.infer<typeof studentChargesSearch>;

/** The integrity runs: only the common paging; the API orders them, newest first. */
export const integrityRunsSearch = z.object({ page, pageSize });

export type IntegrityRunsSearch = z.infer<typeof integrityRunsSearch>;

/** The page of items of one run. */
export const accrualRunSearch = z.object({
  page,
  pageSize,
});

export type AccrualRunSearch = z.infer<typeof accrualRunSearch>;

/** Lines per page of a statement section: the server pages them, and the size is the screen's, not a choice in the address. */
export const STATEMENT_PAGE_SIZE = 25;

/**
 * The statement of account: the student (so a link from another screen opens it already pointed at one), the currency, the
 * period and the page of lines. A part that does not hold is dropped, so a bad address never breaks the screen; an empty
 * period is the server's default, the last 12 months.
 */
export const statementSearch = z.object({
  studentId: optionalId,
  currency: z
    .string()
    .regex(/^[A-Z]{3}$/)
    .optional()
    .catch(undefined),
  from: z.string().regex(ISO_DAY).optional().catch(undefined),
  to: z.string().regex(ISO_DAY).optional().catch(undefined),
  page,
  /** The page of the history of credit applications of the student, counted from 1 like `page`. */
  creditPage: page,
  /** The page of the transfers of credit of the student, counted from 1 like `page`. */
  transferPage: page,
  /** The page of the refunds of credit of the student, counted from 1 like `page`. */
  refundPage: page,
});

export type StatementSearch = z.infer<typeof statementSearch>;

/** The states a manual charge request is listed in, as the server derives them. */
export const MANUAL_CHARGE_LIST_STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"] as const;

/**
 * The inbox of manual charge requests: the common paging, the order the API accepts (when it was requested, the due date or the total) and its filter,
 * the status. A part that does not hold is dropped, so a bad address never breaks the screen.
 */
export const manualChargesSearch = z.object({
  page,
  pageSize,
  sort: sortOf(["requestedAt", "dueOn", "total"]),
  status: z.enum(MANUAL_CHARGE_LIST_STATUSES).optional().catch(undefined),
});

export type ManualChargesSearch = z.infer<typeof manualChargesSearch>;

/** The states an adjustment request is listed in, as the server derives them. */
export const ADJUSTMENT_LIST_STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"] as const;

/**
 * The inbox of adjustment requests: the common paging, the order the API accepts (when it was requested, or the amount) and its filter, the status.
 * A part that does not hold is dropped, so a bad address never breaks the screen.
 */
export const adjustmentsSearch = z.object({
  page,
  pageSize,
  sort: sortOf(["requestedAt", "amount"]),
  status: z.enum(ADJUSTMENT_LIST_STATUSES).optional().catch(undefined),
});

export type AdjustmentsSearch = z.infer<typeof adjustmentsSearch>;
