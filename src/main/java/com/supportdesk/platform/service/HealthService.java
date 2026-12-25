package com.supportdesk.platform.service;

import com.supportdesk.azure.client.AzureDevOpsClient;
import com.supportdesk.azure.config.AzureDevOpsProperties;
import com.supportdesk.common.config.JobStatusRegistry;
import com.supportdesk.common.config.JobStatusRegistry.State;
import com.supportdesk.platform.dto.HealthDtos.AzureStatus;
import com.supportdesk.platform.dto.HealthDtos.HealthDto;
import com.supportdesk.platform.dto.HealthDtos.HealthStatus;
import com.supportdesk.platform.dto.HealthDtos.JobDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * E10-S2: checks what the portal depends on. Only the database makes it DOWN: with Azure away, escalations wait in the
 * outbox and agents keep working (E5-S3).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HealthService
{
    /** The endpoint is public: however often it is called, the database and Azure are asked once per this time. */
    static final Duration REUSE = Duration.ofSeconds(10);
    static final Duration DATABASE_TIMEOUT = Duration.ofSeconds(5);

    private final DataSource dataSource;
    private final AzureDevOpsClient azure;
    private final AzureDevOpsProperties azureProperties;
    private final JobStatusRegistry jobs;
    private final Clock clock;

    private HealthDto last;

    public synchronized HealthDto check()
    {
        Instant now = clock.instant();
        if (last == null || !now.isBefore(last.checkedAt().plus(REUSE))) {
            HealthStatus database = database();
            AzureStatus azureStatus = azure();
            List<JobDto> jobList = jobs.all().stream()
                    .map(job -> new JobDto(job.name(), job.state(), job.interval().toSeconds(), job.lastFinishedAt()))
                    .toList();
            last = new HealthDto(overall(database, azureStatus, jobList), database, azureStatus, jobList,
                    clock.instant());
        }
        return last;
    }

    private static HealthStatus overall(HealthStatus database, AzureStatus azure, List<JobDto> jobs)
    {
        if (database == HealthStatus.DOWN) {
            return HealthStatus.DOWN;
        }
        boolean jobProblem = jobs.stream().anyMatch(job -> job.state() == State.FAILED || job.state() == State.LATE);
        return azure == AzureStatus.UNREACHABLE || jobProblem ? HealthStatus.DEGRADED : HealthStatus.UP;
    }

    /** On its own thread: the pool waits up to 30 seconds for a dead database, and a health check must answer sooner. */
    private HealthStatus database()
    {
        try {
            boolean valid = CompletableFuture.supplyAsync(this::canConnect, task -> Thread.ofVirtual().start(task))
                    .get(DATABASE_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            return valid ? HealthStatus.UP : HealthStatus.DOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return HealthStatus.DOWN;
        } catch (ExecutionException | TimeoutException e) {
            log.error("Health check: the database cannot be reached", e);
            return HealthStatus.DOWN;
        }
    }

    private boolean canConnect()
    {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid((int) DATABASE_TIMEOUT.toSeconds());
        } catch (SQLException e) {
            throw new CompletionException(e);
        }
    }

    private AzureStatus azure()
    {
        if (!azureProperties.sending()) {
            return AzureStatus.OFF;
        }
        try {
            azure.ping();
            return AzureStatus.REACHABLE;
        } catch (RuntimeException e) {
            log.warn("Health check: Azure DevOps cannot be reached: {}", e.getMessage());
            return AzureStatus.UNREACHABLE;
        }
    }
}
