/**
 * The public API of {@code scholarships} for the module that accrues charges: {@link
 * com.confia.scholarships.application.api.DiscountBenefits}, the read-only view of what the discounts in force of a student offer on a
 * charge (docs/cortes/scholarships-discounts.md), and {@link
 * com.confia.scholarships.application.api.AwardBenefits}, the read-only view of what the approved awards in force of a student offer
 * on a charge (docs/cortes/scholarships-awards.md), with the plain types it answers (no type of the scholarships domain crosses the
 * boundary), and {@link com.confia.scholarships.application.api.ScholarshipExemptions}, the read of the scholarships a late-fee rule exempts and of the ones a
 * student holds (docs/cortes/collections-dunning-rules.md).
 *
 * <p><b>{@code @NamedInterface("api")}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumers are {@code charges}, whose accrual engine applies the benefit of an approved award to the charges it
 * generates, in the preview, in the run of the worker and in the simulator, and {@code collections}, whose rule of the late fee names exempt
 * scholarships and whose simulation asks which ones a student holds. This package is a nested one so the rest of {@code
 * scholarships.application} stays internal to the module.
 */
@org.springframework.modulith.NamedInterface("api")
package com.confia.scholarships.application.api;
