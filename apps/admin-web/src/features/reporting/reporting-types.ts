import type { RangeContinuityResponseOutput, SequenceContinuityDetailResponseOutput, VoidedNumberResponseOutput } from "@confia/contracts/admin";

// Types the presentation components of this feature read. They come from the generated contracts, not from shared/api: a presentation
// component never imports the API client module, not even for a type (admin-presentation-is-pure).
export type RangeContinuity = RangeContinuityResponseOutput;
export type ContinuityDocumentType = RangeContinuity["documentType"];
export type ContinuityRangeStatus = RangeContinuity["status"];
export type SequenceContinuityDetail = SequenceContinuityDetailResponseOutput;
export type VoidedNumber = VoidedNumberResponseOutput;
