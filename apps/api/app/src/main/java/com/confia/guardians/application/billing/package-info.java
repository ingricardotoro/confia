/**
 * The read-only view of the fiscal identity of a guardian that {@code guardians} publishes to the other modules: {@link
 * com.confia.guardians.application.billing.GuardianBillingDirectory} and the {@link
 * com.confia.guardians.application.billing.GuardianBillingDirectory.BillingIdentity} it answers. Nothing else of the registry is public.
 *
 * <p><b>{@code @NamedInterface("billing")}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumer is {@code invoicing}, whose issuance of an invoice copies the name and the RTN of the guardian who paid
 * (or, when the payment names none, of the billing recipient of the student) into the document, without importing the domain of {@code
 * guardians} nor reading its tables (docs/cortes/invoicing-invoice-issuance.md). The RTN is encrypted by column and bound to the row of
 * the guardian, so only this module can decrypt it: it leaves here once, in memory, for a document that the law requires it on. The
 * interface is this nested package and not {@code guardians.application} itself, so the use cases and the repositories of the registry
 * stay internal to the module.
 */
@org.springframework.modulith.NamedInterface("billing")
package com.confia.guardians.application.billing;
