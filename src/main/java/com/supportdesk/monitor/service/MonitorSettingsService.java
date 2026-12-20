package com.supportdesk.monitor.service;

import com.supportdesk.incident.service.IncidentSettingsService;
import com.supportdesk.monitor.config.MonitorProperties;
import com.supportdesk.monitor.dto.MonitorDtos.MonitorSettingsDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;

/**
 * E8-S4: the thresholds the Rules page shows next to the rules and the job runs. The grouping thresholds are read
 * live from app_settings (so an edit shows at once); the duplicate window, job interval and batch size come from
 * configuration and are read-only here.
 */
@Service
public class MonitorSettingsService
{
    private final IncidentSettingsService incidentSettings;
    private final MonitorProperties props;
    private final Duration interval;

    public MonitorSettingsService(IncidentSettingsService incidentSettings, MonitorProperties props,
                                  @Value("${supportdesk.monitor.interval:1m}") Duration interval)
    {
        this.incidentSettings = incidentSettings;
        this.props = props;
        this.interval = interval;
    }

    /** GET /api/admin/monitor/settings */
    @Transactional(readOnly = true)
    public MonitorSettingsDto current()
    {
        return new MonitorSettingsDto(
                incidentSettings.minAffectedCustomers(),
                (int) incidentSettings.groupingWindow().toMinutes(),
                props.duplicateWindow().toMinutes(),
                interval.toSeconds(),
                props.batchSize(),
                props.enabled());
    }
}