package com.supportdesk.notification.dto;

import com.supportdesk.notification.enums.NotificationType;

/**
 * What to tell people, without saying who. Start from one of the factories; they set what the notification opens.
 *
 * @param causedById the user whose action caused it; they are never notified of it. Null when a job or Azure did it.
 */
public record NotificationMessage(NotificationType type, String title, String body, Long ticketNumber,
                                  Long incidentId, Long guideId, Long causedById)
{
    public static NotificationMessage forTicket(NotificationType type, Long ticketNumber, String title, String body)
    {
        return new NotificationMessage(type, title, body, ticketNumber, null, null, null);
    }

    public static NotificationMessage forIncident(NotificationType type, Long incidentId, String title, String body)
    {
        return new NotificationMessage(type, title, body, null, incidentId, null, null);
    }

    public static NotificationMessage forGuide(NotificationType type, Long guideId, String title, String body)
    {
        return new NotificationMessage(type, title, body, null, null, guideId, null);
    }

    /** Opens nothing, e.g. SEARCH_RATE_LIMITED. */
    public static NotificationMessage of(NotificationType type, String title, String body)
    {
        return new NotificationMessage(type, title, body, null, null, null, null);
    }

    public NotificationMessage causedBy(Long userId)
    {
        return new NotificationMessage(type, title, body, ticketNumber, incidentId, guideId, userId);
    }
}
