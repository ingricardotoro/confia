import { reportUnknownProblem, stripQueryAndFragment, type UnknownProblemFinding } from "./report-unknown-problem.ts";

/** The codes the backend publishes today (docs/ui-ux/04, §9, its dated note, and the cuts of the academic structure, the students, the enrollments, the guardians, the imports, the catalog, the charges, the cashbox, the payments, the scholarships and the CAI ranges of the invoicing). */
export const KNOWN_PROBLEM_CODES = [
  "authentication-failed",
  "second-factor-invalid",
  "session-expired",
  "csrf-invalid",
  "mfa-already-enrolled",
  "validation-failed",
  "unsupported-media-type",
  "too-many-requests",
  "capacity-exceeded",
  "internal-error",
  "authentication-required",
  "token-invalid",
  "token-expired",
  "forbidden",
  "resource-not-found",
  "academic-year-overlap",
  "academic-year-already-active",
  "academic-year-closed",
  "duplicate-name",
  "duplicate-payment-concept-code",
  "inactive-reference",
  "duplicate-student-code",
  "duplicate-national-id",
  "student-not-active",
  "section-full",
  "duplicate-active-enrollment",
  "invalid-enrollment-state",
  "transfer-year-mismatch",
  "invalid-responsibility-split",
  "guardian-not-active",
  "consent-channel-unavailable",
  "import-not-simulated",
  "import-file-changed",
  "price-validity-overlap",
  "price-list-archived",
  "duplicate-tax-rate-code",
  "tax-rate-period-overlap",
  "plan-not-editable",
  "plan-without-items",
  "duplicate-plan-item",
  "stale-version",
  "accrual-run-in-progress",
  "plan-item-invalid",
  "idempotency-key-missing",
  "idempotency-payload-mismatch",
  "duplicate-account-code",
  "account-in-use",
  "posting-account-invalid",
  "charge-already-voided",
  "charge-not-voidable",
  "cash-session-already-open",
  "cash-session-not-open",
  "cash-session-not-awaiting-approval",
  "cash-expected-negative",
  "cash-difference-reason-required",
  "cash-approval-same-actor",
  "posting-accounts-incomplete",
  "duplicate-transfer-reference",
  "self-approval-forbidden",
  "payment-not-declared",
  "charge-has-payments",
  "duplicate-scholarship-code",
  "scholarship-benefit-locked",
  "scholarship-award-overlap",
  "invalid-award-state",
  "scholarship-scope-locked",
  "duplicate-discount-code",
  "discount-benefit-locked",
  "discount-scope-locked",
  "discount-assignment-overlap",
  "invalid-discount-assignment-state",
  "discount-pending-approval",
  "invalid-discount-change-state",
  "discount-terms-changed",
  "approval-expired",
  "manual-charge-already-decided",
  "manual-charge-terms-changed",
  "manual-charge-tax-unavailable",
  "student-not-enrolled",
  "adjustment-exceeds-balance",
  "charge-not-adjustable",
  "adjustment-already-decided",
  "charge-has-adjustments",
  "payment-not-reversible",
  "payment-reversal-pending",
  "payment-reversal-already-decided",
  "nothing-to-apply",
  "transfer-exceeds-available",
  "not-a-sibling",
  "credit-transferred",
  "credit-transfer-already-decided",
  "refund-exceeds-available",
  "not-a-guardian-of-student",
  "credit-refunded",
  "credit-refund-already-decided",
  "credit-refund-not-approved",
  "cai-range-overlap",
  "cai-range-active-exists",
  "cai-range-expired",
  "invalid-cai-range-state",
  "payment-not-invoiceable",
  "payment-already-invoiced",
  "no-active-cai-range",
  "cai-range-exhausted",
  "cai-range-deadline-passed",
  "invoice-receiver-missing",
  "payment-nothing-to-invoice",
  "payment-invoiced",
  "credit-note-exceeds-uncredited",
  "credit-note-reason-required",
  "credit-note-same-actor",
  "credit-note-invoice-voided",
  "credit-note-exceeds-charge-posting",
  "credit-note-students-differ",
  "invalid-fiscal-document",
  "fiscal-document-already-voided",
  "invoice-has-credit-notes",
  "invoice-void-window-closed",
  "invoice-void-request-pending",
  "invoice-void-request-already-decided",
  "invoice-void-request-expired",
  "invoice-void-reason-invalid",
  "invoice-void-issuer-cannot-decide",
  "invoice-void-requester-cannot-decide",
] as const;

export type ProblemCode = (typeof KNOWN_PROBLEM_CODES)[number];

/**
 * An error response reduced to what the interface may use. `title`, `detail` and `instance` are not in
 * the type, so they cannot be shown or logged by mistake (AW49, AW55; docs/ui-ux/04, §9).
 */
export interface ApiProblem {
  readonly status: number;
  readonly code: ProblemCode | "unknown";
  readonly traceId?: string;
  readonly errors: readonly { readonly field: string; readonly reason: string }[];
  readonly retryAfterSeconds?: number;
}

const PROBLEM_TYPE_PREFIX = "https://confia.hn/problems/";
const MAX_FIELD_ERRORS = 50;
const DEFAULT_RETRY_AFTER_SECONDS = 60;
const MAX_RETRY_AFTER_SECONDS = 3600;
const WHOLE_SECONDS = /^[1-9]\d*$/;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** The exact type `https://confia.hn/problems/<code>` with a known code; anything else is unknown (AW47). */
function codeOf(type: unknown): ProblemCode | undefined {
  if (typeof type !== "string" || !type.startsWith(PROBLEM_TYPE_PREFIX)) return undefined;
  const code = type.slice(PROBLEM_TYPE_PREFIX.length);
  return KNOWN_PROBLEM_CODES.find((known) => known === code);
}

function fieldErrorsOf(value: unknown): ApiProblem["errors"] {
  if (!Array.isArray(value)) return [];
  const errors: { field: string; reason: string }[] = [];
  for (const entry of value as unknown[]) {
    if (isRecord(entry) && typeof entry.field === "string" && typeof entry.reason === "string") {
      errors.push({ field: entry.field, reason: entry.reason });
    }
  }
  return errors.slice(0, MAX_FIELD_ERRORS);
}

/** Whole seconds only; absent, zero, text or an HTTP date give 60, and a long wait is cut to an hour (AW52, AW53). */
function retryAfterSecondsOf(header: string | null): number {
  if (header === null || !WHOLE_SECONDS.test(header)) return DEFAULT_RETRY_AFTER_SECONDS;
  return Math.min(Number(header), MAX_RETRY_AFTER_SECONDS);
}

async function bodyOf(response: Response): Promise<Record<string, unknown>> {
  try {
    const parsed: unknown = JSON.parse(await response.text());
    return isRecord(parsed) ? parsed : {};
  } catch {
    return {};
  }
}

/**
 * Turns an error response into an `ApiProblem` and never throws. It does not use `ProblemDetail.safeParse`:
 * `instance` arrives relative and `zod.url()` would reject every real error (design.md D7), so it reads
 * `type`, `traceId` and `errors` one by one. An unknown case is reported, without its body, through
 * `report`.
 */
export async function readProblem(
  response: Response,
  report: (finding: UnknownProblemFinding) => void = reportUnknownProblem,
): Promise<ApiProblem> {
  const { status } = response;
  const body = await bodyOf(response);
  const code = codeOf(body.type);
  const traceId = typeof body.traceId === "string" ? { traceId: body.traceId } : {};

  if (code === undefined) {
    report(typeof body.type === "string" ? { status, type: stripQueryAndFragment(body.type) } : { status });
    return { status, code: "unknown", errors: [], ...traceId };
  }
  return {
    status,
    code,
    // The split of the guardians of a student names its reason in `errors` too (`[{ field: "links", reason }]`).
    errors: code === "validation-failed" || code === "invalid-responsibility-split" ? fieldErrorsOf(body.errors) : [],
    ...traceId,
    ...(code === "too-many-requests" ? { retryAfterSeconds: retryAfterSecondsOf(response.headers.get("Retry-After")) } : {}),
  };
}
