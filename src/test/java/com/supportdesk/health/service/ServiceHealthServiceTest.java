package com.supportdesk.health.service;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthNotice;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthResponse;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthRow;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthSettingsDto;
import com.supportdesk.health.enums.ServiceHealthStatus;
import com.supportdesk.health.service.ServiceHealthSignals.CustomerHit;
import com.supportdesk.health.service.ServiceHealthSignals.IncidentHit;
import com.supportdesk.health.service.ServiceHealthSignals.NoticeHit;
import com.supportdesk.monitor.entity.MonitorJobRun;
import com.supportdesk.monitor.enums.JobTrigger;
import com.supportdesk.monitor.repository.MonitorJobRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceHealthServiceTest
{
    private static final Instant NOW = Instant.parse("2026-11-24T12:00:00Z");

    private final FakeSignals signals = new FakeSignals();
    private final ServiceHealthSettingsService settings = mock(ServiceHealthSettingsService.class);
    private final MonitorJobRunRepository monitorRuns = mock(MonitorJobRunRepository.class);
    private ServiceHealthService service;

    @BeforeEach
    void setUp()
    {
        service = new ServiceHealthService(signals, settings, monitorRuns, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(1));
        when(settings.current()).thenReturn(new ServiceHealthSettingsDto(5, 15));
        finishedAt(NOW.minusSeconds(30));
    }

    @Test
    void everyFixedServiceAppearsOnMobileAndWebEvenWithNoErrors()
    {
        ServiceHealthResponse panel = service.panel();

        assertThat(panel.dataStale()).isFalse();
        assertThat(panel.services()).hasSize(11);                     // 5 services x 2 platforms + Mobile app
        assertThat(panel.services()).allMatch(row -> row.status() == ServiceHealthStatus.OPERATIONAL);
        assertThat(panel.services()).extracting(ServiceHealthRow::service)
                .contains("AUTH", "OTP", "PAYMENTS", "CARDS", "TRANSFERS", "MOBILE_APP");
        assertThat(panel.services()).filteredOn(row -> row.service().equals("MOBILE_APP"))
                .extracting(ServiceHealthRow::platform).containsExactly(Platform.MOBILE);
    }

    @Test
    void anOpenIncidentIsDownUntilItsTicketsAreClosedAndACriticalTicketIsOnlyANotice()
    {
        signals.incidents.add(new IncidentHit(Platform.MOBILE, "PAYMENTS", 12L));
        signals.notices.add(new NoticeHit(Platform.WEB, "auth", 2104L, true, true));

        ServiceHealthResponse panel = service.panel();

        ServiceHealthRow payments = row(panel, "PAYMENTS", Platform.MOBILE);
        assertThat(payments.status()).isEqualTo(ServiceHealthStatus.DOWN);
        assertThat(payments.openIncidentIds()).containsExactly(12L);

        ServiceHealthRow auth = row(panel, "AUTH", Platform.WEB);
        assertThat(auth.status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
        assertThat(auth.notices()).containsExactly(new ServiceHealthNotice(2104L, true, true));
    }

    @Test
    void fiveDistinctCustomersDegradeThatServiceOnly()
    {
        customers(Platform.MOBILE, "TRANSFERS", 1, 5);
        customers(Platform.MOBILE, "CARDS", 1, 4);

        ServiceHealthResponse panel = service.panel();

        assertThat(row(panel, "TRANSFERS", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.DEGRADED);
        assertThat(row(panel, "CARDS", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
    }

    @Test
    void aBranchIncidentAndAnUnknownServiceDoNotCreateRows()
    {
        signals.incidents.add(new IncidentHit(Platform.BRANCH, "PAYMENTS", 9L));
        customers(Platform.MOBILE, "SOMETHING_ELSE", 1, 20);
        signals.incidents.add(new IncidentHit(Platform.WEB, "MOBILE_APP", 10L));        // the app has no WEB row

        assertThat(service.panel().services()).hasSize(11);
        assertThat(service.panel().services()).allMatch(row -> row.status() == ServiceHealthStatus.OPERATIONAL);
    }

    @Test
    void aMonitorThatHasNotRunRecentlyMarksQuietRowsUnknown()
    {
        finishedAt(NOW.minus(Duration.ofMinutes(5)).minusSeconds(1));

        ServiceHealthResponse panel = service.panel();

        assertThat(panel.dataStale()).isTrue();
        assertThat(panel.services()).allMatch(row -> row.status() == ServiceHealthStatus.UNKNOWN);
    }

    @Test
    void downRowsAreListedBeforeOperationalOnes()
    {
        signals.incidents.add(new IncidentHit(Platform.WEB, "TRANSFERS", 3L));

        assertThat(service.panel().services().get(0).service()).isEqualTo("TRANSFERS");
        assertThat(service.panel().services().get(0).status()).isEqualTo(ServiceHealthStatus.DOWN);
    }

    // ---- tickets and categories reach the right row ----

    @Test
    void incidentsNamedByTheirCategoryLandOnThePanelsService()
    {
        signals.incidents.add(new IncidentHit(Platform.MOBILE, "OTP", 1L));               // INC-1 in production
        signals.incidents.add(new IncidentHit(Platform.WEB, "AUTHENTICATION", 2L));
        signals.incidents.add(new IncidentHit(Platform.MOBILE, "MOBILE_APP", 3L));

        ServiceHealthResponse panel = service.panel();

        // OTP has its own row: INC-1 turns OTP · Mobile DOWN, not Login
        assertThat(row(panel, "OTP", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.DOWN);
        assertThat(row(panel, "OTP", Platform.MOBILE).openIncidentIds()).containsExactly(1L);
        assertThat(row(panel, "AUTH", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
        assertThat(row(panel, "AUTH", Platform.WEB).openIncidentIds()).containsExactly(2L);
        assertThat(row(panel, "MOBILE_APP", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.DOWN);
    }

    @Test
    void customersWithTicketsCountTowardsDegradedAndEachCustomerOnlyOnce()
    {
        // 3 customers with monitor errors on AUTH, 2 more calling about Authentication (= AUTH), customer 1 also
        // calling; and 4 OTP callers, which stay on the OTP row
        customers(Platform.MOBILE, "AUTH", 1, 3);
        signals.customers.add(new CustomerHit(Platform.MOBILE, "AUTHENTICATION", 4));
        signals.customers.add(new CustomerHit(Platform.MOBILE, "AUTHENTICATION", 5));
        signals.customers.add(new CustomerHit(Platform.MOBILE, "AUTHENTICATION", 1));
        customers(Platform.MOBILE, "OTP", 20, 4);
        customers(Platform.MOBILE, "PAYMENTS", 10, 4);                                  // 4 callers: not enough

        ServiceHealthResponse panel = service.panel();

        ServiceHealthRow auth = row(panel, "AUTH", Platform.MOBILE);
        assertThat(auth.distinctCustomers()).isEqualTo(5);
        assertThat(auth.status()).isEqualTo(ServiceHealthStatus.DEGRADED);
        assertThat(row(panel, "OTP", Platform.MOBILE).distinctCustomers()).isEqualTo(4);
        assertThat(row(panel, "OTP", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
        assertThat(row(panel, "PAYMENTS", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
        assertThat(row(panel, "AUTH", Platform.WEB).status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
    }

    @Test
    void criticalAgentTicketsAreNoticesUnderTheirCategorysService()
    {
        signals.notices.add(new NoticeHit(Platform.MOBILE, "OTP", 2119L, true, false));
        signals.notices.add(new NoticeHit(Platform.MOBILE, "MOBILE_APP", 2123L, false, true));

        ServiceHealthResponse panel = service.panel();

        assertThat(row(panel, "OTP", Platform.MOBILE).notices()).containsExactly(new ServiceHealthNotice(2119L, true, false));
        assertThat(row(panel, "AUTH", Platform.MOBILE).notices()).isEmpty();
        assertThat(row(panel, "MOBILE_APP", Platform.MOBILE).notices()).containsExactly(new ServiceHealthNotice(2123L, false, true));
        assertThat(row(panel, "OTP", Platform.MOBILE).status()).isEqualTo(ServiceHealthStatus.OPERATIONAL);
    }

    private void customers(Platform platform, String service, long firstId, int count)
    {
        for (long id = firstId; id < firstId + count; id++) {
            signals.customers.add(new CustomerHit(platform, service, id));
        }
    }

    private void finishedAt(Instant at)
    {
        MonitorJobRun run = new MonitorJobRun(JobTrigger.SCHEDULE, at);
        run.finish(at);
        when(monitorRuns.findFirstByOrderByStartedAtDescIdDesc()).thenReturn(Optional.of(run));
    }

    private static ServiceHealthRow row(ServiceHealthResponse panel, String service, Platform platform)
    {
        return panel.services().stream()
                .filter(candidate -> candidate.service().equals(service) && candidate.platform() == platform)
                .findFirst()
                .orElseThrow();
    }

    private static final class FakeSignals implements ServiceHealthSignals
    {
        private final List<IncidentHit> incidents = new ArrayList<>();
        private final List<CustomerHit> customers = new ArrayList<>();
        private final List<NoticeHit> notices = new ArrayList<>();

        @Override
        public List<IncidentHit> openIncidentsWithOpenTickets()
        {
            return incidents;
        }

        @Override
        public List<CustomerHit> affectedCustomersSince(Instant from)
        {
            return customers;
        }

        @Override
        public List<NoticeHit> openTicketNotices()
        {
            return notices;
        }
    }
}
