package com.supportdesk.platform;

import com.supportdesk.azure.client.AzureDevOpsClient;
import com.supportdesk.azure.config.AzureDevOpsProperties;
import com.supportdesk.azure.config.AzureDevOpsProperties.Mode;
import com.supportdesk.azure.exception.AzureDevOpsException;
import com.supportdesk.common.config.JobStatusRegistry;
import com.supportdesk.platform.dto.HealthDtos.AzureStatus;
import com.supportdesk.platform.dto.HealthDtos.HealthStatus;
import com.supportdesk.platform.service.HealthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** E10-S2: which problem gives which status. */
class HealthServiceTest
{
    private static final Instant NOW = Instant.parse("2027-01-01T10:00:00Z");

    private final DataSource dataSource = mock();
    private final AzureDevOpsClient azure = mock();
    private final Clock clock = mock();
    private final JobStatusRegistry jobs = new JobStatusRegistry(clock);

    @BeforeEach
    void allWell() throws SQLException
    {
        when(clock.instant()).thenReturn(NOW);
        Connection connection = mock();
        when(connection.isValid(anyInt())).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(connection);
    }

    @Test
    void upWhenEverythingAnswers()
    {
        var health = service(Mode.REST).check();
        assertThat(health.status()).isEqualTo(HealthStatus.UP);
        assertThat(health.azureDevOps()).isEqualTo(AzureStatus.REACHABLE);
    }

    @Test
    void downWithoutTheDatabase() throws SQLException
    {
        when(dataSource.getConnection()).thenThrow(new SQLException("no route to host"));
        assertThat(service(Mode.REST).check().status()).isEqualTo(HealthStatus.DOWN);
    }

    @Test
    void degradedWithoutAzure_becauseAgentsCanStillWork()
    {
        doThrow(new AzureDevOpsException("timeout")).when(azure).ping();
        var health = service(Mode.REST).check();
        assertThat(health.status()).isEqualTo(HealthStatus.DEGRADED);
        assertThat(health.azureDevOps()).isEqualTo(AzureStatus.UNREACHABLE);
        assertThat(health.database()).isEqualTo(HealthStatus.UP);
    }

    @Test
    void azureSwitchedOffIsNotAProblem()
    {
        var health = service(Mode.OFF).check();
        assertThat(health.status()).isEqualTo(HealthStatus.UP);
        assertThat(health.azureDevOps()).isEqualTo(AzureStatus.OFF);
        verifyNoInteractions(azure);
    }

    @Test
    void degradedWhenAJobFailed()
    {
        jobs.tracked("monitor", Duration.ofMinutes(1), () -> {
            throw new IllegalStateException("boom");
        }).run();
        assertThat(service(Mode.OFF).check().status()).isEqualTo(HealthStatus.DEGRADED);
    }

    @Test
    void repeatedCallsReuseTheResultForTenSeconds() throws SQLException
    {
        HealthService service = service(Mode.REST);
        service.check();
        when(clock.instant()).thenReturn(NOW.plusSeconds(9));
        service.check();
        verify(dataSource, times(1)).getConnection();
        when(clock.instant()).thenReturn(NOW.plusSeconds(10));
        service.check();
        verify(dataSource, times(2)).getConnection();
    }

    private HealthService service(Mode mode)
    {
        return new HealthService(dataSource, azure, new AzureDevOpsProperties(mode, "bank", "support", "Bug", "pat",
                "https://portal", "secret", null, null), jobs, clock);
    }
}
