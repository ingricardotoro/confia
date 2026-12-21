import type { CaiRangeResponseOutput } from "@confia/contracts/admin";

// Types the presentation components of this feature read. They come from the generated contracts, not from shared/api: a presentation
// component never imports the API client module, not even for a type (admin-presentation-is-pure).
export type CaiRange = CaiRangeResponseOutput;
export type CaiRangeStatus = CaiRange["status"];
export type CaiAlertLevel = CaiRange["consumption"]["alertLevel"];
