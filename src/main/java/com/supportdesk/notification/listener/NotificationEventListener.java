package com.supportdesk.notification.listener;

import com.supportdesk.azure.event.AzureWorkItemCreatedEvent;
import com.supportdesk.azure.event.SreResolvedEvent;
import com.supportdesk.guide.event.GuidePublishedEvent;
import com.supportdesk.incident.event.IncidentCreatedEvent;
import com.supportdesk.notification.listener.NotificationRecipients.Delivery;
import com.supportdesk.notification.service.NotificationService;
import com.supportdesk.ticket.event.SlaAtRiskEvent;
import com.supportdesk.ticket.event.SlaBreachedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.supportdesk.azure.event.SreUpdateRequestedEvent;
import com.supportdesk.customer.event.SearchRateLimitedEvent;
import java.util.List;

/**
 * E9-S2: tells agents what happened to their tickets.
 * <p>
 * Every listener runs after the change has committed, because a notification is not taken back when the change rolls
 * back; {@link NotificationService} saves each one in a transaction of its own for the same reason. The words and the
 * people are in {@link NotificationRecipients}: this class only connects Spring's events to it, one method per event.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener
{
    private final NotificationRecipients recipients;
    private final NotificationService notificationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWorkItemCreated(AzureWorkItemCreatedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSreResolved(SreResolvedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSlaAtRisk(SlaAtRiskEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSlaBreached(SlaBreachedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onIncidentCreated(IncidentCreatedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onGuidePublished(GuidePublishedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSreUpdateRequested(SreUpdateRequestedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    /** After completion, not after commit: the refused search rolls its transaction back. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    public void onSearchRateLimited(SearchRateLimitedEvent event)
    {
        send(recipients.deliveriesFor(event));
    }

    private void send(List<NotificationRecipients.Delivery> deliveries)
    {
        for (NotificationRecipients.Delivery delivery : deliveries) {
            try {
                notificationService.notifyUsers(delivery.recipients(), delivery.message());
            } catch (RuntimeException e) {      // the agent's failed: the leader must still hear it
                log.error("Notification {} was not saved", delivery.message().type(), e);
            }
        }
    }
}
