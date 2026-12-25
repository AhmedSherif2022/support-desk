package com.supportdesk.health.service;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthNotice;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthResponse;
import com.supportdesk.health.dto.ServiceHealthDtos.ServiceHealthRow;
import com.supportdesk.health.enums.BankService;
import com.supportdesk.health.enums.ServiceHealthStatus;
import com.supportdesk.health.service.ServiceHealthSignals.CustomerHit;
import com.supportdesk.health.service.ServiceHealthSignals.IncidentHit;
import com.supportdesk.health.service.ServiceHealthSignals.NoticeHit;
import com.supportdesk.monitor.entity.MonitorJobRun;
import com.supportdesk.monitor.repository.MonitorJobRunRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The agent home panel. Computed on each request from open incidents, monitor errors and open tickets (automatic and
 * agent). Every service name is mapped to a row with {@link BankService#normalize}: a ticket counts under its top
 * category (AUTHENTICATION under AUTH; OTP has its own row), so tickets, incidents and errors of one service meet on one row.
 */
@Service
public class ServiceHealthService
{
    /** How late the monitor job may be before a quiet row becomes UNKNOWN. */
    static final Duration LATE_BY = Duration.ofMinutes(4);

    private final ServiceHealthSignals signals;
    private final ServiceHealthSettingsService settings;
    private final MonitorJobRunRepository monitorRuns;
    private final Clock clock;
    private final Duration staleAfter;

    public ServiceHealthService(ServiceHealthSignals signals, ServiceHealthSettingsService settings,
                                MonitorJobRunRepository monitorRuns, Clock clock,
                                @Value("${supportdesk.monitor.interval:1m}") Duration monitorInterval)
    {
        this.signals = signals;
        this.settings = settings;
        this.monitorRuns = monitorRuns;
        this.clock = clock;
        this.staleAfter = monitorInterval.plus(LATE_BY);
    }


    @Transactional(readOnly = true)
    public ServiceHealthResponse panel()
    {
        Instant now = clock.instant();
        var thresholds = settings.current();
        int windowMinutes = thresholds.windowMinutes();
        int minCustomers = thresholds.minCustomers();
        Instant from = now.minus(Duration.ofMinutes(windowMinutes));

        Optional<MonitorJobRun> latest = monitorRuns.findFirstByOrderByStartedAtDescIdDesc();
        Instant lastActivity = latest.map(ServiceHealthService::activityAt).orElse(null);
        boolean dataStale = lastActivity == null || lastActivity.isBefore(now.minus(staleAfter));

        Map<Key, List<Long>> incidents = new LinkedHashMap<>();
        for (IncidentHit hit : signals.openIncidentsWithOpenTickets()) {
            String service = BankService.normalize(hit.service());
            if (known(hit.platform(), service)) {
                incidents.computeIfAbsent(new Key(hit.platform(), service), k -> new ArrayList<>())
                        .add(hit.incidentId());
            }
        }

        // A customer with a monitor error and an open ticket on the same row counts once.
        Map<Key, Set<Long>> affected = new LinkedHashMap<>();
        for (CustomerHit hit : signals.affectedCustomersSince(from)) {
            String service = BankService.normalize(hit.service());
            if (known(hit.platform(), service)) {
                affected.computeIfAbsent(new Key(hit.platform(), service), k -> new HashSet<>()).add(hit.customerId());
            }
        }

        Map<Key, Map<Long, boolean[]>> notices = new LinkedHashMap<>();
        for (NoticeHit hit : signals.openTicketNotices()) {
            String service = BankService.normalize(hit.service());
            if (!known(hit.platform(), service)) {
                continue;
            }
            notices.computeIfAbsent(new Key(hit.platform(), service), k -> new LinkedHashMap<>())
                    .merge(hit.ticketNumber(), new boolean[] {hit.critical(), hit.slaBreached()},
                            (left, right) -> new boolean[] {left[0] || right[0], left[1] || right[1]});
        }

        List<ServiceHealthRow> rows = new ArrayList<>();
        for (BankService service : BankService.values()) {
            for (Platform platform : service.platforms()) {
                Key key = new Key(platform, service.name());
                List<Long> incidentIds = incidents.getOrDefault(key, List.of());
                int distinct = affected.getOrDefault(key, Set.of()).size();
                rows.add(new ServiceHealthRow(service.name(), platform,
                        ServiceHealthClassifier.classify(!incidentIds.isEmpty(), distinct, minCustomers, dataStale),
                        distinct, incidentIds, noticeList(notices.get(key))));
            }
        }
        rows.sort(ROW_ORDER);
        return new ServiceHealthResponse(dataStale, now, lastActivity, windowMinutes, minCustomers, rows);
    }

    private static List<ServiceHealthNotice> noticeList(Map<Long, boolean[]> byTicket)
    {
        if (byTicket == null || byTicket.isEmpty()) {
            return List.of();
        }
        return byTicket.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new ServiceHealthNotice(entry.getKey(), entry.getValue()[0], entry.getValue()[1]))
                .toList();
    }

    private static boolean known(Platform platform, String service)
    {
        return platform != null && BankService.shown(service, platform);     // MOBILE_APP has no WEB row
    }

    private static Instant activityAt(MonitorJobRun run)
    {
        return run.getFinishedAt() != null ? run.getFinishedAt() : run.getStartedAt();
    }

    private static final Comparator<ServiceHealthRow> ROW_ORDER = Comparator
            .comparingInt((ServiceHealthRow row) -> switch (row.status()) {
                case DOWN -> 0;
                case DEGRADED -> 1;
                case UNKNOWN -> 2;
                case OPERATIONAL -> 3;
            })
            .thenComparing(ServiceHealthRow::service)
            .thenComparing(row -> row.platform().name());

    private record Key(Platform platform, String service) {}
}
