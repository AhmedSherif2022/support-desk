package com.supportdesk.notification;

import com.supportdesk.notification.dto.NotificationMessage;
import com.supportdesk.notification.listener.NotificationEventListener;
import com.supportdesk.notification.listener.NotificationRecipients;
import com.supportdesk.notification.listener.NotificationRecipients.Delivery;
import com.supportdesk.notification.service.NotificationService;
import com.supportdesk.ticket.event.SlaBreachedEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.supportdesk.notification.enums.NotificationType.SLA_BREACHED;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** One event can tell two people: a failure for the first must not cost the second theirs. */
class NotificationEventListenerTest
{
    @Test
    void theLeaderStillHearsABreach_whenTheAgentsNotificationFails()
    {
        NotificationRecipients recipients = mock(NotificationRecipients.class);
        NotificationService service = mock(NotificationService.class);
        SlaBreachedEvent breach = new SlaBreachedEvent(1L, 2001L, 100, Instant.now());
        NotificationMessage toAgent = NotificationMessage.forTicket(SLA_BREACHED, 2001L, "Yours", null);
        NotificationMessage toLeader = NotificationMessage.forTicket(SLA_BREACHED, 2001L, "Your team's", null);
        when(recipients.deliveriesFor(breach)).thenReturn(
                List.of(new Delivery(toAgent, List.of(7L)), new Delivery(toLeader, List.of(8L))));
        doThrow(new IllegalStateException("database busy")).when(service).notifyUsers(List.of(7L), toAgent);

        new NotificationEventListener(recipients, service).onSlaBreached(breach);

        verify(service).notifyUsers(List.of(8L), toLeader);
    }
}
