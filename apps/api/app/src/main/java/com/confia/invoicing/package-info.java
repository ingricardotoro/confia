/**
 * The {@code invoicing} capability: the fiscal documents of the SAR regime of Honduras (docs/04-cumplimiento-fiscal-sar.md).
 * Its first cut is the CAI ranges (docs/cortes/invoicing-cai-ranges.md): the registration of the ranges the SAR authorizes,
 * their activation by a person other than the registrant (dual control, docs/03-seguridad.md, section 5.3), their
 * suspension, and the consumption of each one (numbers used, days left, alert level), with the use case {@code
 * ManageCaiRanges} and its five routes under {@code /api/v1/invoicing/cai-ranges}. What the SAR authorized never changes
 * and a range is never deleted: the database refuses both.
 *
 * <p>Out of scope of this cut: the issuance of documents and the assignment of correlatives (INV-26, INV-27), the alert
 * thresholds per institution and the {@code CaiRangeThresholdReached} event, and the expiry of a pending approval. Every
 * format and threshold that docs/04 marks as PENDING VALIDATION is provisional here, and no real fiscal document is issued
 * until the accountant validates them (risk R02).
 */
package com.confia.invoicing;
