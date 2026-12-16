package com.supportdesk.monitor.controller;

import com.supportdesk.monitor.dto.ErrorRuleDtos.CreateErrorRuleRequest;
import com.supportdesk.monitor.dto.ErrorRuleDtos.ErrorRuleDto;
import com.supportdesk.monitor.dto.ErrorRuleDtos.RuleSavedDto;
import com.supportdesk.monitor.dto.ErrorRuleDtos.UpdateErrorRuleRequest;
import com.supportdesk.monitor.service.ErrorRuleAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@RequiredArgsConstructor
public class ErrorRuleAdminController implements ErrorRuleAdminApi
{
    private final ErrorRuleAdminService service;

    @Override
    public List<ErrorRuleDto> list()
    {
        return service.list();
    }

    @Override
    public RuleSavedDto create(CreateErrorRuleRequest request)
    {
        return service.create(request);
    }

    @Override
    public RuleSavedDto update(String errorCode, UpdateErrorRuleRequest request)
    {
        return service.update(errorCode, request);
    }
}
