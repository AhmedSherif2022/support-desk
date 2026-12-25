package com.supportdesk.notification.dto;

import com.supportdesk.notification.entity.Notification;
import com.supportdesk.notification.enums.NotificationType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/** What the Notifications screen, the nav badge and Home show (E9-S1). */
public final class NotificationDtos
{
    private NotificationDtos()
    {
    }

    public record NotificationDto(
            @Schema(example = "41") Long id,
            NotificationType type,
            @Schema(example = "SRE resolved #2001: call the customer to confirm") String title,
            @Schema(description = "More detail; may be null.",
                    example = "Expired certificate on the login service was renewed.") String body,
            @Schema(description = "The ticket to open, or null. A TEAM_LEADER has no access to tickets: show it as text.",
                    example = "#2001") String ticketNumber,
            @Schema(description = "The incident to open, or null.", example = "7") Long incidentId,
            @Schema(description = "The guide to open, or null.", example = "3") Long guideId,
            Instant createdAt,
            @Schema(description = "True when it was unread before this request, so the list can highlight what is new.")
            boolean unread)
    {
        public static NotificationDto from(Notification n, boolean unread)
        {
            return new NotificationDto(n.getId(), n.getType(), n.getTitle(), n.getBody(),
                    n.getTicketNumber() == null ? null : "#" + n.getTicketNumber(),
                    n.getIncidentId(), n.getGuideId(), n.getCreatedAt(), unread);
        }
    }

    public record NotificationSummaryDto(
            @Schema(description = "All my unread notifications, for the nav badge.", example = "6") long unreadCount,
            @Schema(description = "The latest 4 unread ones, newest first, for Home.") List<NotificationDto> latestUnread)
    {
    }
}
