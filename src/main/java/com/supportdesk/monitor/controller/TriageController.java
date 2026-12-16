package com.supportdesk.monitor.controller;

import com.supportdesk.monitor.dto.TriageDtos.TriageResponse;
import com.supportdesk.monitor.service.TriageService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@RequiredArgsConstructor
public class TriageController implements TriageApi
{
    private final TriageService triageService;

    @Override
    public TriageResponse list()
    {
        return triageService.list();
    }
}
