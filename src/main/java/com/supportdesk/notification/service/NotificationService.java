package com.supportdesk.notification.service;

import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.notification.dto.NotificationDtos.NotificationDto;
import com.supportdesk.notification.dto.NotificationDtos.NotificationSummaryDto;
import com.supportdesk.notification.dto.NotificationMessage;
import com.supportdesk.notification.entity.Notification;
import com.supportdesk.notification.event.NotificationCreatedEvent;
import com.supportdesk.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;

/**
 * E9-S1: stores notifications and serves each person their own.
 * <p>
 * The notify methods save in a transaction of their own, because they are called from after-commit listeners, where
 * the original transaction can no longer save anything. So call them only once the change itself has committed: a
 * notification is not taken back when the caller rolls back.
 */
@Service
@RequiredArgsConstructor
public class NotificationService
{
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final CurrentUserService currentUserService;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** Tells these people, once each. Inactive users and the person who caused it are left out. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyUsers(Collection<Long> userIds, NotificationMessage message)
    {
        save(userRepository.findActiveIds(userIds), message);
    }

    /** Tells every active user with this role, except the person who caused it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyRole(Role role, NotificationMessage message)
    {
        save(userRepository.findActiveIdsByRole(role), message);
    }

    /**
     * My notifications, newest first. Opening the list (its first page) marks all of mine read; the rows still say
     * which ones were unread until now.
     */
    @Transactional
    public Page<NotificationDto> open(Pageable pageable)
    {
        Long me = currentUserService.getCurrentUserId();
        // The database keeps microseconds: cut to them, so the rows marked here are recognised when read back.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // Mark first, then read: one that arrives in between is shown unread and stays unread.
        if (pageable.getPageNumber() == 0) {
            notificationRepository.markAllRead(me, now);
        }
        return notificationRepository
                .findByRecipientIdOrderByIdDesc(me, PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()))
                .map(n -> NotificationDto.from(n, n.getReadAt() == null || n.getReadAt().equals(now)));
    }

    /** The nav badge and Home. Marks nothing read. */
    @Transactional(readOnly = true)
    public NotificationSummaryDto summary()
    {
        Long me = currentUserService.getCurrentUserId();
        List<NotificationDto> latest = notificationRepository.findTop4ByRecipientIdAndReadAtIsNullOrderByIdDesc(me)
                .stream().map(n -> NotificationDto.from(n, true)).toList();
        return new NotificationSummaryDto(notificationRepository.countByRecipientIdAndReadAtIsNull(me), latest);
    }

    private void save(List<Long> recipients, NotificationMessage message)
    {
        Instant now = clock.instant();
        List<Notification> saved = notificationRepository.saveAll(recipients.stream()
                .filter(id -> !id.equals(message.causedById()))
                .map(id -> new Notification(id, message, now))
                .toList());
        saved.forEach(n -> events.publishEvent(
                new NotificationCreatedEvent(n.getRecipientId(), NotificationDto.from(n, true))));
    }
}
