package com.supportdesk.platform.controller;

import com.supportdesk.platform.dto.HealthDtos.HealthDto;
import com.supportdesk.platform.dto.HealthDtos.HealthStatus;
import com.supportdesk.platform.service.HealthService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class HealthController implements HealthApi
{
    private final HealthService healthService;

    @Override
    public ResponseEntity<HealthDto> health()
    {
        HealthDto health = healthService.check();
        return ResponseEntity
                .status(health.status() == HealthStatus.DOWN ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK)
                .body(health);
    }
}
