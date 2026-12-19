package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideAnalyticsDtos.GuideAnalyticsDto;
import com.supportdesk.guide.service.GuideAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@RequiredArgsConstructor
public class GuideAnalyticsController implements GuideAnalyticsApi
{
    private final GuideAnalyticsService guideAnalyticsService;

    @Override
    public GuideAnalyticsDto analytics(int days)
    {
        return guideAnalyticsService.analytics(days);
    }
}
