package com.supportdesk.notification.controller;

import com.supportdesk.common.dto.PageResponse;
import com.supportdesk.notification.dto.NotificationDtos.NotificationDto;
import com.supportdesk.notification.dto.NotificationDtos.NotificationSummaryDto;
import com.supportdesk.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class NotificationController implements NotificationApi
{
    private final NotificationService notificationService;

    @Override
    public PageResponse<NotificationDto> open(Pageable pageable)
    {
        return PageResponse.of(notificationService.open(pageable));
    }

    @Override
    public NotificationSummaryDto summary()
    {
        return notificationService.summary();
    }
}
