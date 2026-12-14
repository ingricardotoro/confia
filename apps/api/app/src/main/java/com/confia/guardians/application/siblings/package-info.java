/**
 * The read-only view of the siblings of a student that {@code guardians} publishes to the other modules: {@link
 * com.confia.guardians.application.siblings.StudentSiblings}. Nothing else of the registry is public.
 *
 * <p><b>{@code @NamedInterface}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumer is {@code payments}, whose transfer of a credit balance to a sibling asks who the siblings of a
 * student are and checks again, under the lock, that two students still are (docs/cortes/payments-credit-transfer.md), without
 * importing the domain of {@code guardians} nor reading its tables. The interface is this nested package and not {@code
 * guardians.application} itself, so the use cases and the repositories of the registry stay internal to the module.
 */
@org.springframework.modulith.NamedInterface("siblings")
package com.confia.guardians.application.siblings;
