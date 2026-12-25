package com.supportdesk.notification.service;

import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.event.UserLoggedOutEvent;
import com.supportdesk.auth.security.AuthenticatedUser;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.guide.event.GuidePublishedEvent;
import com.supportdesk.notification.dto.NotificationDtos.NotificationDto;
import com.supportdesk.notification.event.NotificationCreatedEvent;
import com.supportdesk.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * E9-S2: the one real-time channel, GET /api/notifications/stream. Every open screen holds one server-sent-events
 * stream. It carries the user's own new notifications and, for agents, guide publishes (E7-S7).
 * <p>
 * Everything is sent after the change has committed: a screen told earlier would reload and still get the old data.
 * <p>
 * shortcut: the open screens live in this instance's memory, so a screen connected to another instance hears nothing
 * until it reconnects; move to a shared broker once the app runs on more than one instance.
 * <p>
 * shortcut: events are sent one screen after the other on the thread that caused them; give the channel its own threads
 * if a slow screen ever delays the others.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationStreamService
{
    static final String NOTIFICATION = "notification";
    static final String GUIDE_UPDATED = "guide-updated";
    /** The client reconnects when a stream ends; this bounds how long a dead connection is kept. */
    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(30);

    private record Screen(Long userId, Role role, SseEmitter stream)
    {
    }

    private final CurrentUserService currentUserService;
    private final NotificationRepository notificationRepository;
    private final List<Screen> screens = new CopyOnWriteArrayList<>();

    /**
     * @param lastEventId the id of the last notification this screen received, to get the ones it missed since. Null on
     *                    a first connection, which starts from now.
     */
    public SseEmitter open(Long lastEventId)
    {
        AuthenticatedUser me = currentUserService.getCurrentUser();
        SseEmitter stream = new SseEmitter(STREAM_TIMEOUT.toMillis());
        Screen screen = new Screen(me.id(), me.role(), stream);
        stream.onCompletion(() -> screens.remove(screen));
        stream.onTimeout(stream::complete);
        stream.onError(error -> screens.remove(screen));

        // Listen first, then look up what was missed, so nothing falls in between (it may arrive twice instead). The
        // lock keeps a new notification behind the missed ones: the last id a screen has seen must cover them all.
        // shortcut: ids are given before the commit, so a lower id can still arrive after a higher one; a screen that
        // drops exactly between the two finds that notification in the list, not on the stream.
        synchronized (screen) {
            screens.add(screen);
            try {
                // Sends the headers, so the client knows it is open, and the id to start from: a screen that drops before
                // its first notification can still ask for what it missed.
                long from = lastEventId != null ? lastEventId : notificationRepository.findLastId(me.id());
                send(screen, SseEmitter.event().id(String.valueOf(from)).comment("connected"));
                if (lastEventId != null) {
                    notificationRepository.findByRecipientIdAndIdGreaterThanOrderById(me.id(), lastEventId)
                            .forEach(n -> send(screen, event(NotificationDto.from(n, n.getReadAt() == null))));
                }
            } catch (RuntimeException e) {
                screens.remove(screen);
                throw e;
            }
        }
        return stream;
    }

    @TransactionalEventListener
    public void onNotification(NotificationCreatedEvent created)
    {
        sendTo(screen -> screen.userId().equals(created.recipientId()), () -> event(created.notification()));
    }

    /**
     * E7-S7: agents' screens ask for their recommendations again. It has no id, so a screen's last id stays that of a
     * notification; a missed publish comes back as the GUIDE_UPDATED notification every agent also gets.
     */
    @TransactionalEventListener
    public void onGuidePublished(GuidePublishedEvent published)
    {
        sendTo(screen -> screen.role() == Role.AGENT,
                () -> SseEmitter.event().name(GUIDE_UPDATED).data(published, MediaType.APPLICATION_JSON));
    }

    /** Logging out revokes the user's tokens, so the screens opened with them end too. */
    @TransactionalEventListener
    public void onLogout(UserLoggedOutEvent loggedOut)
    {
        close(screen -> screen.userId().equals(loggedOut.userId()));
    }

    /** Keeps proxies from closing a quiet stream, and finds the screens that are gone. */
    @Scheduled(fixedRate = 25, timeUnit = TimeUnit.SECONDS)
    public void heartbeat()
    {
        sendTo(screen -> true, () -> SseEmitter.event().comment("heartbeat"));
    }

    /** Without this a graceful shutdown waits its full 30 seconds for the open streams. */
    @EventListener(ContextClosedEvent.class)
    public void onShutdown()
    {
        close(screen -> true);
    }

    private static SseEventBuilder event(NotificationDto notification)
    {
        return SseEmitter.event().id(String.valueOf(notification.id())).name(NOTIFICATION)
                .data(notification, MediaType.APPLICATION_JSON);
    }

    private void sendTo(Predicate<Screen> who, Supplier<SseEventBuilder> event)
    {
        screens.stream().filter(who).forEach(screen -> {
            synchronized (screen) {
                send(screen, event.get());
            }
        });
    }

    private void send(Screen screen, SseEventBuilder event)
    {
        try {
            screen.stream().send(event);
        } catch (IOException | IllegalStateException e) {   // the user closed the screen
            screens.remove(screen);
        }
    }

    private void close(Predicate<Screen> which)
    {
        screens.stream().filter(which).forEach(screen -> screen.stream().complete());
    }
}
