package com.supportdesk.common.config;

import com.supportdesk.azure.service.OutboxWorker;
import com.supportdesk.azure.service.ReconciliationJob;
import com.supportdesk.guide.service.ScheduledPublishJob;
import com.supportdesk.monitor.service.MonitorJob;
import com.supportdesk.ticket.service.SlaScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.time.Duration;

/**
 * When every background job runs. They share the clock (see {@link AlignedTrigger}): in production they all run
 * together every 15 minutes, which lets the Neon database sleep in between and stay inside its compute quota
 * (application-prod.yml). Not used when scheduling is off (TicketConfig).
 */
@Configuration
public class JobSchedules implements SchedulingConfigurer
{
    private final MonitorJob monitorJob;
    private final SlaScheduler slaScheduler;
    private final OutboxWorker outboxWorker;
    private final ReconciliationJob reconciliationJob;
    private final ScheduledPublishJob publishJob;
    private final JobStatusRegistry jobStatus;
    private final Duration monitorInterval;
    private final Duration slaInterval;
    private final Duration outboxInterval;
    private final Duration reconciliationInterval;
    private final Duration publishInterval;

    public JobSchedules(MonitorJob monitorJob, SlaScheduler slaScheduler, OutboxWorker outboxWorker,
                        ReconciliationJob reconciliationJob, ScheduledPublishJob publishJob, JobStatusRegistry jobStatus,
                        @Value("${supportdesk.monitor.interval:1m}") Duration monitorInterval,
                        @Value("${supportdesk.tickets.sla.refresh-interval:1m}") Duration slaInterval,
                        @Value("${supportdesk.azure.outbox.poll-interval:15s}") Duration outboxInterval,
                        @Value("${supportdesk.azure.reconciliation.interval:15m}") Duration reconciliationInterval,
                        @Value("${supportdesk.guides.publish-interval:1m}") Duration publishInterval)
    {
        this.monitorJob = monitorJob;
        this.slaScheduler = slaScheduler;
        this.outboxWorker = outboxWorker;
        this.reconciliationJob = reconciliationJob;
        this.publishJob = publishJob;
        this.jobStatus = jobStatus;
        this.monitorInterval = monitorInterval;
        this.slaInterval = slaInterval;
        this.outboxInterval = outboxInterval;
        this.reconciliationInterval = reconciliationInterval;
        this.publishInterval = publishInterval;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar)
    {
        add(registrar, "error-monitor", monitorInterval, monitorJob::scheduledRun);
        add(registrar, "sla-refresh", slaInterval, slaScheduler::refreshOpenTickets);
        add(registrar, "azure-outbox", outboxInterval, outboxWorker::scheduledRun);
        add(registrar, "azure-reconciliation", reconciliationInterval, reconciliationJob::run);
        add(registrar, "guide-publish", publishInterval, publishJob::scheduledRun);
    }

    private void add(ScheduledTaskRegistrar registrar, String name, Duration interval, Runnable job)
    {
        registrar.addTriggerTask(jobStatus.tracked(name, interval, job), new AlignedTrigger(interval));
    }
}
