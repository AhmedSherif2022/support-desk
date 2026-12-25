package com.supportdesk.platform.dto;

import com.supportdesk.common.config.JobStatusRegistry;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/** E10-S2: what GET /health returns. It is public, so it never holds an error text, a host name or a setting. */
public final class HealthDtos
{
    private HealthDtos()
    {
    }

    public enum HealthStatus
    {
        UP,
        DEGRADED,
        DOWN
    }

    public enum AzureStatus
    {
        REACHABLE,
        UNREACHABLE,
        OFF
    }

    public record HealthDto(
            @Schema(description = "DOWN: the database cannot be reached (HTTP 503). DEGRADED: the portal works, but "
                    + "Azure DevOps cannot be reached or a job failed or is late.", example = "UP") HealthStatus status,
            @Schema(description = "UP or DOWN.", example = "UP") HealthStatus database,
            @Schema(description = "OFF: the Azure DevOps integration is not switched on.", example = "REACHABLE")
            AzureStatus azureDevOps,
            @Schema(description = "The background jobs; empty when scheduling is off.") List<JobDto> jobs,
            @Schema(description = "When this was checked. A result is reused for 10 seconds.",
                    example = "2026-12-25T10:00:00Z") Instant checkedAt)
    {
    }

    public record JobDto(
            @Schema(example = "error-monitor") String name,
            @Schema(description = "WAITING: no run finished since the app started. LATE: a run was due and did not "
                    + "finish.", example = "OK") JobStatusRegistry.State state,
            @Schema(description = "Seconds between runs.", example = "900") long intervalSeconds,
            @Schema(example = "2026-12-25T09:45:02Z", nullable = true) Instant lastFinishedAt)
    {
    }
}
