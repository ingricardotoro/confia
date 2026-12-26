import {
  RangeContinuityPageResponse,
  RangeContinuityResponse,
  SequenceContinuityDetailResponse,
  VoidedNumberResponse,
  type RangeContinuityResponseOutput,
  type SequenceContinuityDetailResponseOutput,
  type VoidedNumberResponseOutput,
} from "@confia/contracts/admin";
import type { ContractResponse } from "../../test/contract-responses.ts";

/**
 * The fiscal sequence continuity the tests, and the simulated API, answer with (invoicing-sequence-continuity cut). Like every builder of the test
 * support, each one checks its body against the generated contract before returning it, so a contract that moves breaks the test that uses it. Every
 * figure is a whole number the server counted; nothing here adds, compares or derives one, so a range that is built inconsistent is the test's choice.
 * The CAI and the accounts are fictitious, and the contract carries no text of a void reason: only its code.
 */
const JSON_TYPE = "application/json";

export class ContinuityContractViolation extends Error {
  constructor(responseName: string, fields: readonly string[]) {
    super(`${responseName} breaks the contract at: ${fields.length === 0 ? "(root)" : fields.join(", ")}`);
    this.name = "ContinuityContractViolation";
  }
}

interface Schema<T> {
  safeParse(input: unknown):
    | { readonly success: true; readonly data: T }
    | { readonly success: false; readonly error: { readonly issues: readonly { readonly path: readonly PropertyKey[] }[] } };
}

function checked<T>(name: string, schema: Schema<T>, body: unknown): T {
  const parsed = schema.safeParse(body);
  if (parsed.success) return parsed.data;
  throw new ContinuityContractViolation(
    name,
    parsed.error.issues.map((issue) => issue.path.map(String).join(".")).filter((path) => path !== ""),
  );
}

export type RangeContinuityBody = RangeContinuityResponseOutput;
export type VoidedNumberBody = VoidedNumberResponseOutput;
export type SequenceContinuityDetailBody = SequenceContinuityDetailResponseOutput;

/**
 * An active range of invoices, 001-002, numbers 1 to 1,000, with seven documents consumed (one voided with its approved decision) and no gap:
 * the calm state the report expects. Every override is the server's own figure.
 */
export function rangeContinuity(override: Partial<RangeContinuityBody> = {}): RangeContinuityBody {
  return checked("RangeContinuityResponse", RangeContinuityResponse, {
    id: "00000000-0000-4000-8000-000000cc0001",
    cai: "A1B2C3-D4E5F6-A7B8C9-D0E1F2-A3B4C5-D6",
    documentType: "invoice",
    establishmentCode: "001",
    emissionPointCode: "002",
    rangeFrom: 1,
    rangeTo: 1000,
    authorizedNumbers: 1000,
    currentNumber: 7,
    issued: 7,
    inForce: 6,
    voided: 1,
    justifiedVoided: 1,
    voidedWithoutDecision: 0,
    missingNumbers: 0,
    unjustifiedGaps: 0,
    documentsBeyondCounter: 0,
    unusedNumbers: 0,
    availableNumbers: 993,
    hasIntegrityDefect: false,
    status: "active",
    authorizedOn: "2026-11-01",
    issuanceDeadline: "2027-10-31",
    ...override,
  });
}

/** A range with an unjustified gap of `gaps` numbers: a severe integrity defect, flagged as the server flags it. */
export function rangeWithGaps(gaps = 2, override: Partial<RangeContinuityBody> = {}): RangeContinuityBody {
  return rangeContinuity({
    id: "00000000-0000-4000-8000-000000cc0002",
    cai: "B1B2C3-B4B5B6-B7B8B9-B0B1B2-B3B4B5-B6",
    missingNumbers: gaps,
    unjustifiedGaps: gaps,
    hasIntegrityDefect: true,
    ...override,
  });
}

export function rangeContinuityPage(
  items: readonly unknown[],
  paging: { readonly page?: number; readonly size?: number; readonly total?: number } = {},
): ContractResponse {
  const body = checked("RangeContinuityPageResponse", RangeContinuityPageResponse, {
    items,
    page: paging.page ?? 0,
    size: paging.size ?? 25,
    total: paging.total ?? items.length,
  });
  return { status: 200, body, contentType: JSON_TYPE };
}

/** A voided number backed by an approved decision: who decided, when, and the code of the reason (never its text). */
export function voidedNumber(override: Partial<VoidedNumberBody> = {}): VoidedNumberBody {
  return checked("VoidedNumberResponse", VoidedNumberResponse, {
    documentId: "00000000-0000-4000-8000-000000dd0001",
    documentNumber: "001-002-01-00000003",
    sequenceNumber: 3,
    issuedAt: "2026-11-20T15:30:00Z",
    justified: true,
    decision: { decidedBy: "00000000-0000-4000-8000-0000000000a3", decidedAt: "2026-11-20T18:10:00Z", reasonCode: "issued_in_error" },
    ...override,
  });
}

/** A voided number with no approved decision behind it: an unjustified gap, with no decision to show. */
export function voidedWithoutDecision(override: Partial<VoidedNumberBody> = {}): VoidedNumberBody {
  return checked("VoidedNumberResponse", VoidedNumberResponse, {
    documentId: "00000000-0000-4000-8000-000000dd0002",
    documentNumber: "001-002-01-00000005",
    sequenceNumber: 5,
    issuedAt: "2026-11-20T15:30:00Z",
    justified: false,
    ...override,
  });
}

export function sequenceContinuityDetail(
  override: Partial<Omit<SequenceContinuityDetailBody, "voidedNumbers">> & {
    readonly voidedNumbers?: { readonly items?: readonly unknown[]; readonly page?: number; readonly size?: number; readonly total?: number };
  } = {},
): ContractResponse {
  const { voidedNumbers = {}, ...rest } = override;
  const items = voidedNumbers.items ?? [voidedNumber()];
  const body = checked("SequenceContinuityDetailResponse", SequenceContinuityDetailResponse, {
    range: rangeContinuity(),
    gapIntervals: [],
    gapIntervalsTruncated: false,
    ...rest,
    voidedNumbers: { items, page: voidedNumbers.page ?? 0, size: voidedNumbers.size ?? 25, total: voidedNumbers.total ?? items.length },
  });
  return { status: 200, body, contentType: JSON_TYPE };
}
