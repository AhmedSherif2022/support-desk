package com.supportdesk.monitor.service;

import com.supportdesk.incident.service.IncidentSettingsService;
import com.supportdesk.monitor.config.MonitorProperties;
import com.supportdesk.monitor.dto.MonitorDtos.MonitorSettingsDto;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MonitorSettingsServiceTest
{
    @Test
    void putsLiveGroupingValuesAndConfiguredValuesInOneAnswer()
    {
        IncidentSettingsService incident = mock(IncidentSettingsService.class);
        when(incident.minAffectedCustomers()).thenReturn(7);
        when(incident.groupingWindow()).thenReturn(Duration.ofMinutes(20));
        MonitorProperties props = new MonitorProperties(true, 100, Duration.ofHours(24));

        MonitorSettingsDto dto = new MonitorSettingsService(incident, props, Duration.ofMinutes(1)).current();

        assertThat(dto).isEqualTo(new MonitorSettingsDto(7, 20, 1440, 60, 100, true));
    }
}