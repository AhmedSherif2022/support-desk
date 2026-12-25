package com.supportdesk.notification.controller;

import com.supportdesk.notification.service.NotificationStreamService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class NotificationStreamController implements NotificationStreamApi
{
    private final NotificationStreamService streamService;

    @Override
    public SseEmitter stream(Long lastEventId)
    {
        return streamService.open(lastEventId);
    }
}
