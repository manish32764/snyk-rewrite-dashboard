package com.snykrewrite.dashboard.planning.tracking;

import com.snykrewrite.dashboard.ingestion.application.ReportIngestedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Every new scan updates every active plan: items whose vulnerabilities disappeared are marked done. */
@Component
class PlanScanListener {

    private static final Logger log = LoggerFactory.getLogger(PlanScanListener.class);

    private final TrackedPlanService plans;

    PlanScanListener(TrackedPlanService plans) {
        this.plans = plans;
    }

    @EventListener
    void onReportIngested(ReportIngestedEvent event) {
        try {
            plans.reconcileActivePlans();
        } catch (RuntimeException e) {
            log.warn("Plan reconciliation after upload {} failed; plans will catch up on the next refresh", event.uploadId(), e);
        }
    }
}
