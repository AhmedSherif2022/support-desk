package com.supportdesk.notification.entity;

import com.supportdesk.notification.dto.NotificationMessage;
import com.supportdesk.notification.enums.NotificationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * E9-S1: one message for one person. Only readAt ever changes, and only through the bulk update in the repository, so
 * this has no version or updatedAt (no BaseEntity).
 */
@Entity
@Table(name = "notifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification
{
    private static final int MAX_TITLE = 200;
    private static final int MAX_BODY = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long recipientId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private NotificationType type;

    @Column(nullable = false, updatable = false, length = MAX_TITLE)
    private String title;

    @Column(updatable = false, length = MAX_BODY)
    private String body;

    @Column(updatable = false)
    private Long ticketNumber;

    @Column(updatable = false)
    private Long incidentId;

    @Column(updatable = false)
    private Long guideId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** Null while unread. */
    private Instant readAt;

    public Notification(Long recipientId, NotificationMessage message, Instant now)
    {
        this.recipientId = recipientId;
        this.type = message.type();
        this.title = shorten(message.title(), MAX_TITLE);
        this.body = shorten(message.body(), MAX_BODY);
        this.ticketNumber = message.ticketNumber();
        this.incidentId = message.incidentId();
        this.guideId = message.guideId();
        this.createdAt = now;
    }

    /** A long guide title or SRE summary is cut, so it never costs the person the notification. */
    private static String shorten(String text, int max)
    {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
