import { RegisterCaiRangeRequest, SuspendCaiRangeRequest } from "@confia/contracts/admin";
import type { RegisterCaiRangeRequest as RegisterBody } from "@confia/contracts/admin";
import { reasonsFromSchema, requiredReasons } from "../../shared/forms/schema-reasons.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { CaiDocumentType } from "../../shared/api/invoicing-operations.ts";

export type CaiRangeField =
  | "cai"
  | "documentType"
  | "establishmentCode"
  | "emissionPointCode"
  | "rangeFrom"
  | "rangeTo"
  | "authorizedOn"
  | "issuanceDeadline";

export const CAI_RANGE_CONTROL_IDS: Readonly<Record<CaiRangeField, string>> = {
  cai: "cai-range-cai",
  documentType: "cai-range-document-type",
  establishmentCode: "cai-range-establishment-code",
  emissionPointCode: "cai-range-emission-point-code",
  rangeFrom: "cai-range-from",
  rangeTo: "cai-range-to",
  authorizedOn: "cai-range-authorized-on",
  issuanceDeadline: "cai-range-issuance-deadline",
};

const FIELDS = Object.keys(CAI_RANGE_CONTROL_IDS) as CaiRangeField[];

/** The document types, in the order a person reads them. */
export const CAI_DOCUMENT_TYPES: readonly CaiDocumentType[] = ["invoice", "credit_note", "debit_note", "receipt"];

export type CaiRangeValues = Readonly<Record<CaiRangeField, string>>;

export const initialCaiRangeValues = (): CaiRangeValues => ({
  cai: "",
  documentType: "invoice",
  establishmentCode: "",
  emissionPointCode: "",
  rangeFrom: "",
  rangeTo: "",
  authorizedOn: "",
  issuanceDeadline: "",
});

/** The window the server accepts for both dates (ISO dates compare as text). */
const FIRST_DAY = "2000-01-01";
const LAST_DAY = "2100-12-31";
const ISO_SHAPE = /^\d{4}-\d{2}-\d{2}$/;

/** A bound typed as text: the whole number it spells when a browser reads it exactly, or the text itself so the schema refuses it. */
function boundOf(raw: string): number | string {
  if (!/^\d{1,16}$/.test(raw)) return raw;
  const bound = Number(raw);
  return Number.isSafeInteger(bound) ? bound : raw;
}

/** What the schema is asked about: the values as typed, with the two bounds as numbers where they spell one. */
export const candidateOf = (values: CaiRangeValues) => ({ ...values, rangeFrom: boundOf(values.rangeFrom), rangeTo: boundOf(values.rangeTo) });

/** The body of the registration. Only called with values that passed `validateCaiRange`, so both bounds are whole numbers. */
export const saveOf = (values: CaiRangeValues): RegisterBody => ({
  cai: values.cai,
  documentType: values.documentType as CaiDocumentType,
  establishmentCode: values.establishmentCode,
  emissionPointCode: values.emissionPointCode,
  rangeFrom: Number(values.rangeFrom),
  rangeTo: Number(values.rangeTo),
  authorizedOn: values.authorizedOn,
  issuanceDeadline: values.issuanceDeadline,
});

/**
 * The reasons the form is refused before sending: the generated request, every text field filled, and the two dates inside the
 * window the server accepts. The rules that compare two fields are in `crossFieldIssues`.
 */
export function validateCaiRange(values: CaiRangeValues): Partial<Record<CaiRangeField, FieldReason>> {
  const reasons = reasonsFromSchema(RegisterCaiRangeRequest, candidateOf(values), FIELDS, { rangeFrom: "positive-whole", rangeTo: "positive-whole" });
  const outside = (value: string) => ISO_SHAPE.test(value) && (value < FIRST_DAY || value > LAST_DAY);
  return {
    ...reasons,
    ...(outside(values.authorizedOn) ? { authorizedOn: "date-range" as const } : {}),
    ...(outside(values.issuanceDeadline) ? { issuanceDeadline: "date-range" as const } : {}),
    ...requiredReasons(values, ["cai", "establishmentCode", "emissionPointCode", "rangeFrom", "rangeTo", "authorizedOn", "issuanceDeadline"]),
  };
}

/**
 * The rules that compare two fields, checked once each field is valid: the last number is not before the first, and the deadline is
 * after the authorization day. They are the server's rules too (it refuses both); here they only spare the round trip.
 */
export function crossFieldIssues(values: CaiRangeValues): readonly { readonly field: string; readonly reason: string }[] {
  const from = boundOf(values.rangeFrom);
  const to = boundOf(values.rangeTo);
  return [
    ...(typeof from === "number" && typeof to === "number" && to < from ? [{ field: "rangeTo", reason: "range-order" }] : []),
    ...(values.issuanceDeadline <= values.authorizedOn ? [{ field: "issuanceDeadline", reason: "deadline-order" }] : []),
  ];
}

/** The reasons a suspension is refused before sending: the reason is required, bounded and free of control characters (the server's own rule). */
export function validateSuspension(values: Readonly<Record<"reason", string>>): Partial<Record<"reason", FieldReason>> {
  const reasons = reasonsFromSchema(SuspendCaiRangeRequest, { reason: values.reason }, ["reason"]);
  return { ...reasons, ...requiredReasons(values, ["reason"]) };
}
