package com.supportdesk.notification.event;

import com.supportdesk.notification.dto.NotificationDtos.NotificationDto;

/**
 * E9: one person got a notification. Published inside the saving transaction, so the real-time channel (E9-S2) must
 * listen with {@code @TransactionalEventListener} (after commit) and send it to the recipient's open screens.
 */
public record NotificationCreatedEvent(Long recipientId, NotificationDto notification)
{
}
