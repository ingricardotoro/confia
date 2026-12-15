import type {
  AccrualPreviewResponseOutput,
  CreditApplicationOutput,
  CreditApplicationPageOutput,
  CreditLineOutput,
  CreditRefundOutput,
  CreditRefundPageOutput,
  CreditSiblingOutput,
  CreditTransferOutput,
  CreditTransferPageOutput,
  CurrencyCreditOutput,
  AccrualRunItemResponseOutput,
  AccrualRunResponseOutput,
  ChargePlanResponseOutput,
  IntegrityFindingResponseOutput,
  IntegrityRunDetailResponseOutput,
  AdjustmentRequestResponseOutput,
  IntegrityRunResponseOutput,
  ManualChargeRequestResponseOutput,
  StudentChargeResponseOutput,
  StudentStatementLineOutput,
  StudentStatementOutput,
  StudentStatementSectionOutput,
} from "@confia/contracts/admin";

// Types the presentation components of this feature read. They come from the generated contracts, not from shared/api: a
// presentation component never imports the API client module, not even for a type (admin-presentation-is-pure).
export type AccrualPreview = AccrualPreviewResponseOutput;
export type AccrualRun = AccrualRunResponseOutput;
export type AccrualRunItem = AccrualRunItemResponseOutput;
export type AccrualRunStatus = AccrualRunResponseOutput["status"];
export type AccrualOutcome = AccrualRunItemResponseOutput["outcome"];
export type ChargePlanStatus = ChargePlanResponseOutput["status"];
export type StudentStatementResponse = StudentStatementOutput;
export type StatementSection = StudentStatementSectionOutput;
export type StatementLine = StudentStatementLineOutput;
export type StudentCharge = StudentChargeResponseOutput;
export type StudentChargeStatus = StudentChargeResponseOutput["status"];
export type IntegrityRun = IntegrityRunResponseOutput;
export type IntegrityRunDetail = IntegrityRunDetailResponseOutput;
export type IntegrityFinding = IntegrityFindingResponseOutput;
export type IntegrityRunStatus = IntegrityRunResponseOutput["status"];
export type IntegrityKind = IntegrityFindingResponseOutput["kind"];

// The manual charge requests (charges-manual-charges cut).
export type ManualCharge = ManualChargeRequestResponseOutput;
export type ManualChargeStatus = ManualChargeRequestResponseOutput["status"];

// The adjustment requests (charges-adjustments cut).
export type Adjustment = AdjustmentRequestResponseOutput;
export type AdjustmentStatus = AdjustmentRequestResponseOutput["status"];
export type CurrencyCredit = CurrencyCreditOutput;
export type CreditLine = CreditLineOutput;
export type CreditApplication = CreditApplicationOutput;
export type CreditApplicationPage = CreditApplicationPageOutput;

// The transfers of credit to a sibling (payments-credit-transfer cut).
export type CreditSibling = CreditSiblingOutput;
export type CreditTransfer = CreditTransferOutput;
export type CreditTransferPage = CreditTransferPageOutput;
export type CreditTransferStatus = CreditTransferOutput["status"];

// The refunds of credit to a guardian (payments-credit-refund cut).
export type CreditRefund = CreditRefundOutput;
export type CreditRefundPage = CreditRefundPageOutput;
export type CreditRefundStatus = CreditRefundOutput["status"];
