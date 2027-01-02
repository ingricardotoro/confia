package com.confia.collections.web.wiring;

import com.confia.collections.application.ManageDunningRules;
import com.confia.collections.application.SimulateLateFees;
import com.confia.collections.web.DunningRuleController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of the web layer of {@code collections} for the administrative process (ADR-0024): it registers the
 * controller of the late-fee rules and nothing else. The use cases it takes come from {@code CollectionsConfiguration}; the controller
 * is registered here and not there because a controller is a class of the {@code web} layer, and an {@code infrastructure} package
 * must not depend on it.
 *
 * <p>The portal and the worker never load it: the isolation tests of the process beans fail if a controller of this module reaches
 * either context.
 */
@Configuration(proxyBeanMethods = false)
public class CollectionsWebConfiguration {

    @Bean
    DunningRuleController dunningRuleController(ManageDunningRules rules, SimulateLateFees simulation) {
        return new DunningRuleController(rules, simulation);
    }
}
