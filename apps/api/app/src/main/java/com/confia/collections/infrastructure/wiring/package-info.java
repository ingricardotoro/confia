/**
 * The administrative process's registration of the {@code collections} module: {@link
 * com.confia.collections.infrastructure.wiring.CollectionsConfiguration} declares, explicitly, the jOOQ adapter of the late-fee
 * rules, the adapters over the public APIs of {@code payments} and {@code scholarships}, and the use cases over them
 * (docs/cortes/collections-dunning-rules.md).
 *
 * <p><b>{@code @NamedInterface}, and who consumes it</b> (ADR-0022: every new named interface names the real consumer that
 * justifies it). The consumer is {@code bootstrap.admin.AdminApplication}, which {@code @Import}s the configuration explicitly, with
 * no component scan (ADR-0024). The portal and the worker never load it. The interface is this nested package and not {@code
 * collections.infrastructure} itself, so the adapters stay internal to the module and only the configuration is public.
 */
@org.springframework.modulith.NamedInterface
package com.confia.collections.infrastructure.wiring;
