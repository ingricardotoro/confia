/**
 * The fictitious CAI ranges of the simulated invoicing (invoicing-cai-ranges cut). Plain data with fixed identifiers, so a journey can name a
 * row and a test can assert on it. Nothing here is imported by the app or by the build. The CAI values and the codes are invented, in the
 * provisional format the backend takes (letters, digits and hyphen; letters and digits for the codes), and no real authorization is written.
 *
 * What the server computes from today in Honduras (the percentage as text, the days remaining and the three alert levels) is kept here as
 * fixed fixture values: the simulator does no calendar maths and the page never computes them. The real rules are tested in the backend.
 */
import { SESSION_ACCOUNT } from "./session-model.ts";

export type CaiDocumentType = "invoice" | "credit_note" | "debit_note" | "receipt";
export type CaiStatus = "pending" | "active" | "exhausted" | "expired" | "suspended";
export type CaiLevel = "none" | "informative" | "warning" | "critical";

/** The consumption fields the server computes, as fixed values. The totals and the remaining numbers are read from the numbers of the range. */
export interface CaiFixture {
  percentConsumed: string;
  daysRemaining: number;
  consumptionLevel: CaiLevel;
  deadlineLevel: CaiLevel;
  alertLevel: CaiLevel;
}

export interface CaiRangeRow {
  id: string;
  cai: string;
  documentType: CaiDocumentType;
  establishmentCode: string;
  emissionPointCode: string;
  rangeFrom: number;
  rangeTo: number;
  currentNumber: number;
  authorizedOn: string;
  issuanceDeadline: string;
  /** The status the range shows (an overdue pending or active range shows `expired`). */
  status: CaiStatus;
  registeredBy: string;
  activatedAt: string | null;
  activatedBy: string | null;
  suspendedAt: string | null;
  suspendedBy: string | null;
  suspensionReason: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
  fixture: CaiFixture;
}

/** The person the session signs in as, and another account that registered or decided what the seed holds. */
export const ME = SESSION_ACCOUNT;
export const OTHER = "00000000-0000-4000-8000-0000000000a2";

/** A valid UUID (version 4, RFC variant) that ends in the number given, so the seeded ids read at a glance. */
export const caiRangeId = (n: number): string => `00000000-0000-4000-8000-0000000b${String(n).padStart(4, "0")}`;

/** The ranges of the seed, in the order a journey names them. */
export const CAI_IDS = {
  /** Pending, registered by another account: the one the person activates. */
  pending: caiRangeId(1),
  /** Active at 70 %, registered by the person. */
  active: caiRangeId(2),
  /** Active at 95 % with the deadline close: a critical alert. */
  critical: caiRangeId(3),
  /** Suspended, with its reason. */
  suspended: caiRangeId(4),
  /** Past its deadline: shown expired. */
  expired: caiRangeId(5),
  /** Pending, for the same establishment, emission point and document type as the active one: activating it is refused. */
  conflicting: caiRangeId(6),
} as const;

const STAMP = "2026-11-01T12:00:00Z";
const NONE: CaiFixture = { percentConsumed: "0.00", daysRemaining: 200, consumptionLevel: "none", deadlineLevel: "none", alertLevel: "none" };

const base = {
  activatedAt: null,
  activatedBy: null,
  suspendedAt: null,
  suspendedBy: null,
  suspensionReason: null,
  createdAt: STAMP,
  updatedAt: STAMP,
  version: 0,
} as const;

export function seededCaiRanges(): CaiRangeRow[] {
  return [
    {
      ...base,
      id: CAI_IDS.pending,
      cai: "A1B2C3-D4E5F6",
      documentType: "invoice",
      establishmentCode: "001",
      emissionPointCode: "001",
      rangeFrom: 1,
      rangeTo: 1000,
      currentNumber: 0,
      authorizedOn: "2026-11-01",
      issuanceDeadline: "2027-07-01",
      status: "pending",
      registeredBy: OTHER,
      fixture: NONE,
    },
    {
      ...base,
      id: CAI_IDS.active,
      cai: "G7H8J9-K1L2M3",
      documentType: "invoice",
      establishmentCode: "001",
      emissionPointCode: "002",
      rangeFrom: 1,
      rangeTo: 1000,
      currentNumber: 700,
      authorizedOn: "2026-10-01",
      issuanceDeadline: "2027-03-31",
      status: "active",
      registeredBy: ME,
      activatedAt: "2026-10-02T15:00:00Z",
      activatedBy: OTHER,
      fixture: { percentConsumed: "70.00", daysRemaining: 102, consumptionLevel: "informative", deadlineLevel: "none", alertLevel: "informative" },
    },
    {
      ...base,
      id: CAI_IDS.critical,
      cai: "N4P5Q6-R7S8T9",
      documentType: "receipt",
      establishmentCode: "002",
      emissionPointCode: "001",
      rangeFrom: 1,
      rangeTo: 200,
      currentNumber: 190,
      authorizedOn: "2026-01-15",
      issuanceDeadline: "2026-12-31",
      status: "active",
      registeredBy: OTHER,
      activatedAt: "2026-01-16T15:00:00Z",
      activatedBy: ME,
      fixture: { percentConsumed: "95.00", daysRemaining: 12, consumptionLevel: "critical", deadlineLevel: "critical", alertLevel: "critical" },
    },
    {
      ...base,
      id: CAI_IDS.suspended,
      cai: "U1V2W3-X4Y5Z6",
      documentType: "credit_note",
      establishmentCode: "001",
      emissionPointCode: "001",
      rangeFrom: 1,
      rangeTo: 500,
      currentNumber: 0,
      authorizedOn: "2026-09-01",
      issuanceDeadline: "2027-06-30",
      status: "suspended",
      registeredBy: OTHER,
      suspendedAt: "2026-09-05T15:00:00Z",
      suspendedBy: OTHER,
      suspensionReason: "Autorización devuelta al SAR para corregir los datos.",
      fixture: { ...NONE, daysRemaining: 193 },
    },
    {
      ...base,
      id: CAI_IDS.expired,
      cai: "B9C8D7-E6F5A4",
      documentType: "debit_note",
      establishmentCode: "001",
      emissionPointCode: "001",
      rangeFrom: 1,
      rangeTo: 100,
      currentNumber: 40,
      authorizedOn: "2025-01-10",
      issuanceDeadline: "2025-12-31",
      status: "expired",
      registeredBy: OTHER,
      activatedAt: "2025-01-11T15:00:00Z",
      activatedBy: ME,
      fixture: { percentConsumed: "40.00", daysRemaining: 0, consumptionLevel: "none", deadlineLevel: "none", alertLevel: "none" },
    },
    {
      ...base,
      id: CAI_IDS.conflicting,
      cai: "J2K3L4-M5N6P7",
      documentType: "invoice",
      establishmentCode: "001",
      emissionPointCode: "002",
      rangeFrom: 1001,
      rangeTo: 2000,
      currentNumber: 1000,
      authorizedOn: "2026-11-10",
      issuanceDeadline: "2027-05-31",
      status: "pending",
      registeredBy: OTHER,
      fixture: { ...NONE, daysRemaining: 163 },
    },
  ];
}

export const emptyCaiRanges = (): CaiRangeRow[] => [];

/** What a range registered during the scenario shows of the figures the server computes. */
export const NEW_RANGE_FIXTURE: CaiFixture = NONE;

/**
 * The invoices of the simulated invoicing (invoicing-invoice-issuance cut). Plain data with fixed identifiers, in the shape the simulated server keeps them:
 * the amounts are integer cents, so the page under test never sees a number it could add. The names, the RTN of the issuer and the CAI are invented; the
 * format of the number and the content hash are the provisional ones the simulator makes. The seeded invoice belongs to the confirmed cash payment of the
 * first scenario of the payments, and is consistent with the range that numbered it (the last number the active range of the seed assigned).
 */
export interface InvoiceLineRow {
  chargeId: string;
  description: string;
  quantity: number;
  unitCents: number;
  discountCents: number;
  /** `null`: the line is exempt. */
  taxRatePercent: string | null;
  taxCents: number;
  totalCents: number;
}

export interface InvoiceRow {
  id: string;
  paymentId: string;
  caiRangeId: string;
  cai: string;
  establishmentCode: string;
  emissionPointCode: string;
  sequenceNumber: number;
  authorizedFrom: number;
  authorizedTo: number;
  issuanceDeadline: string;
  issuedAt: string;
  issuedBy: string;
  receiverName: string;
  receiverHasRtn: boolean;
  lines: InvoiceLineRow[];
  contentHash: string;
}

export const invoiceId = (n: number): string => `00000000-0000-4000-8000-0000000e${String(n).padStart(4, "0")}`;

/** The confirmed cash payment of the first scenario of the payments, which the seeded invoice was issued for. */
export const INVOICED_PAYMENT = "00000000-0000-4000-8000-000000600003";

export const seededInvoices = (issuedBy: string = ME): InvoiceRow[] => [
  {
    id: invoiceId(1),
    paymentId: INVOICED_PAYMENT,
    caiRangeId: CAI_IDS.active,
    cai: "G7H8J9-K1L2M3",
    establishmentCode: "001",
    emissionPointCode: "002",
    sequenceNumber: 700,
    authorizedFrom: 1,
    authorizedTo: 1000,
    issuanceDeadline: "2027-03-31",
    issuedAt: "2026-11-19T15:20:00Z",
    issuedBy,
    receiverName: "Rosa Elena Ejemplo Discua",
    receiverHasRtn: true,
    lines: [
      {
        chargeId: "00000000-0000-4000-8000-000000c10001",
        description: "Mensualidad 2026-11",
        quantity: 1,
        unitCents: 50_000,
        discountCents: 0,
        taxRatePercent: "15.0000",
        taxCents: 7_500,
        totalCents: 57_500,
      },
      {
        chargeId: "00000000-0000-4000-8000-000000c10002",
        description: "Matrícula 2026",
        quantity: 1,
        unitCents: 22_500,
        discountCents: 0,
        taxRatePercent: null,
        taxCents: 0,
        totalCents: 22_500,
      },
    ],
    contentHash: "7d0c5e6b1a94f3d28c6b0e5a49f1d37286ab0c4e9d15f7a32b68c0d4e1f95a73",
  },
];
