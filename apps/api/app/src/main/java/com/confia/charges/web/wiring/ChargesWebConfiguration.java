package com.confia.charges.web.wiring;

import com.confia.charges.application.DecideAdjustment;
import com.confia.charges.application.DecideManualCharge;
import com.confia.charges.application.RequestAdjustment;
import com.confia.charges.application.ViewAdjustments;
import com.confia.charges.web.AdjustmentController;
import com.confia.charges.application.ManageAccrual;
import com.confia.charges.application.ManageChargePlans;
import com.confia.charges.application.ManagePostingAccounts;
import com.confia.charges.application.ListStudentCharges;
import com.confia.charges.application.SimulateCharges;
import com.confia.charges.application.RequestManualCharge;
import com.confia.charges.application.ViewIntegrityRuns;
import com.confia.charges.application.ViewManualCharges;
import com.confia.charges.application.VoidCharge;
import com.confia.charges.web.AccrualController;
import com.confia.charges.web.ChargeController;
import com.confia.charges.web.ChargeSimulationController;
import com.confia.charges.web.IntegrityController;
import com.confia.charges.web.ManualChargeController;
import com.confia.charges.web.ChargePlanController;
import com.confia.charges.web.PostingAccountController;
import com.confia.charges.application.ViewStudentStatement;
import com.confia.charges.web.StatementController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of the web layer of {@code charges} for the administrative process (ADR-0024): it registers the
 * controller of the charge plans and nothing else. The use case it takes comes from {@code ChargesConfiguration}; the
 * controller is registered here and not there because a controller is a class of the {@code web} layer, and an {@code
 * infrastructure} package must not depend on it.
 *
 * <p>The portal and the worker never load it: the isolation tests of the process beans fail if a controller of this
 * module reaches either context.
 */
@Configuration(proxyBeanMethods = false)
public class ChargesWebConfiguration {

    @Bean
    ChargePlanController chargePlanController(ManageChargePlans plans) {
        return new ChargePlanController(plans);
    }

    @Bean
    AccrualController accrualController(ManageAccrual accrual) {
        return new AccrualController(accrual);
    }

    @Bean
    ChargeController chargeController(VoidCharge voidCharge, ListStudentCharges listStudentCharges) {
        return new ChargeController(voidCharge, listStudentCharges);
    }


    @Bean
    AdjustmentController adjustmentController(RequestAdjustment requestAdjustment, DecideAdjustment decideAdjustment,
            ViewAdjustments viewAdjustments) {
        return new AdjustmentController(requestAdjustment, decideAdjustment, viewAdjustments);
    }
    @Bean
    ManualChargeController manualChargeController(RequestManualCharge requestManualCharge,
            DecideManualCharge decideManualCharge, ViewManualCharges viewManualCharges) {
        return new ManualChargeController(requestManualCharge, decideManualCharge, viewManualCharges);
    }

    @Bean
    ChargeSimulationController chargeSimulationController(SimulateCharges simulation) {
        return new ChargeSimulationController(simulation);
    }

    @Bean
    IntegrityController integrityController(ViewIntegrityRuns runs) {
        return new IntegrityController(runs);
    }

    @Bean
    StatementController statementController(ViewStudentStatement statement) {
        return new StatementController(statement);
    }

    @Bean
    PostingAccountController postingAccountController(ManagePostingAccounts postingAccounts) {
        return new PostingAccountController(postingAccounts);
    }
}
