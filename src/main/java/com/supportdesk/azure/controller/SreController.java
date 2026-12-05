package com.supportdesk.azure.controller;

import com.supportdesk.azure.dto.SreDtos.SrePanelDto;
import com.supportdesk.azure.dto.SreDtos.SreUpdateRequest;
import com.supportdesk.azure.service.SrePanelService;
import com.supportdesk.azure.service.SreUpdateRequestService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('AGENT')")
@RequiredArgsConstructor
public class SreController implements SreApi
{
    private final SrePanelService panelService;
    private final SreUpdateRequestService updateRequestService;

    @Override
    public SrePanelDto panel(Long number)
    {
        return panelService.get(number);
    }

    @Override
    public SrePanelDto askForUpdate(Long number, SreUpdateRequest request)
    {
        return updateRequestService.request(number, request);
    }
}
