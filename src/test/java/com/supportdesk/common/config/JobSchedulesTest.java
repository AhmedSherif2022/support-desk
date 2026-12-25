package com.supportdesk.common.config;

import com.supportdesk.azure.service.OutboxWorker;
import com.supportdesk.azure.service.ReconciliationJob;
import com.supportdesk.guide.service.ScheduledPublishJob;
import com.supportdesk.monitor.service.MonitorJob;
import com.supportdesk.ticket.service.SlaScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.SimpleTriggerContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class JobSchedulesTest
{
    private static final Duration QUARTER = Duration.ofMinutes(15);

    @Test
    void runsOnWholeMultiplesOfTheInterval_whateverTheJobTook()
    {
        assertThat(next("10:07:31", null)).isEqualTo(at("10:15:00"));
        assertThat(next("10:15:09", "10:15:00")).isEqualTo(at("10:30:00"));   // took 9 seconds
        assertThat(next("10:47:00", "10:15:00")).isEqualTo(at("11:00:00"));   // took 32 minutes: missed times are skipped
        assertThat(next("10:14:59.999", "10:15:00")).isEqualTo(at("10:30:00"));   // fired early: not twice
    }

    @Test
    void refusesAnIntervalOfZero()
    {
        assertThatThrownBy(() -> new AlignedTrigger(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyJobIsScheduledOnItsOwnInterval()
    {
        MonitorJob monitor = mock();
        SlaScheduler sla = mock();
        OutboxWorker outbox = mock();
        ReconciliationJob reconciliation = mock();
        ScheduledPublishJob publish = mock();
        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();

        JobStatusRegistry status = new JobStatusRegistry(Clock.systemUTC());
        new JobSchedules(monitor, sla, outbox, reconciliation, publish,
                status, Duration.ofMinutes(1), Duration.ofMinutes(2),
                Duration.ofSeconds(15), QUARTER, Duration.ofMinutes(3)).configureTasks(registrar);

        assertThat(registrar.getTriggerTaskList()).extracting(task -> ((AlignedTrigger) task.getTrigger()).interval())
                .containsExactly(Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofSeconds(15), QUARTER,
                        Duration.ofMinutes(3));
        registrar.getTriggerTaskList().forEach(task -> task.getRunnable().run());
        verify(monitor).scheduledRun();
        verify(sla).refreshOpenTickets();
        verify(outbox).scheduledRun();
        verify(reconciliation).run();
        verify(publish).scheduledRun();
        // GET /health lists them by these names, and saw every run
        assertThat(status.all()).extracting(JobStatusRegistry.JobStatus::name).containsExactly("azure-outbox",
                "azure-reconciliation", "error-monitor", "guide-publish", "sla-refresh");
        assertThat(status.all()).allMatch(job -> job.state() == JobStatusRegistry.State.OK);
    }

    private static Instant next(String now, String lastScheduled)
    {
        SimpleTriggerContext context = new SimpleTriggerContext(Clock.fixed(at(now), ZoneOffset.UTC));
        if (lastScheduled != null) {
            context.update(at(lastScheduled), at(lastScheduled), at(now));
        }
        return new AlignedTrigger(QUARTER).nextExecution(context);
    }

    private static Instant at(String time)
    {
        return Instant.parse("2027-01-01T" + time + "Z");
    }
}
