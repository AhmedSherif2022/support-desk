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

import java.util.Optional;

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
        send(recipients.deliveryFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSreResolved(SreResolvedEvent event)
    {
        send(recipients.deliveryFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSlaAtRisk(SlaAtRiskEvent event)
    {
        send(recipients.deliveryFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSlaBreached(SlaBreachedEvent event)
    {
        send(recipients.deliveryFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onIncidentCreated(IncidentCreatedEvent event)
    {
        send(recipients.deliveryFor(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onGuidePublished(GuidePublishedEvent event)
    {
        send(recipients.deliveryFor(event));
    }

    private void send(Optional<Delivery> delivery)
    {
        if (delivery.isEmpty()) {
            log.debug("No one to tell");
            return;
        }
        notificationService.notifyUsers(delivery.get().recipients(), delivery.get().message());
    }
}
