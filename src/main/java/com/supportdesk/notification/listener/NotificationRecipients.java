package com.supportdesk.notification.listener;

import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.enums.Role;
import com.supportdesk.auth.repository.UserRepository;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.enums.OutboxAggregate;
import com.supportdesk.azure.event.AzureWorkItemCreatedEvent;
import com.supportdesk.azure.event.SreResolvedEvent;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.guide.event.GuidePublishedEvent;
import com.supportdesk.incident.event.IncidentCreatedEvent;
import com.supportdesk.notification.dto.NotificationMessage;
import com.supportdesk.notification.enums.NotificationType;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.event.SlaAtRiskEvent;
import com.supportdesk.ticket.event.SlaBreachedEvent;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * E9-S2: the one place that says what each domain event tells an agent, and who hears it.
 * <p>
 * The table below is the whole mapping: one row per event, naming the notification type it becomes. Each row's method
 * says who it goes to and takes the type from its row, so a row and the message it sends can never disagree. Adding an
 * event is one row here and one method on {@link NotificationEventListener}; no other class holds a rule.
 * <p>
 * Two audiences:
 * <ul>
 *   <li><b>one ticket's agent</b> — the agent the ticket is assigned to, else the agent who escalated it to SRE.
 *       Nobody when it has neither: an automatic ticket no agent has taken yet has no one to tell.</li>
 *   <li><b>every active agent</b> — for the two events that are not about one ticket: a known incident starting, and a
 *       guide going live. Inactive users, and the person who caused the event, are dropped by
 *       {@link com.supportdesk.notification.service.NotificationService} itself.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class NotificationRecipients
{
    /** What to say, and to whom. */
    public record Delivery(NotificationMessage message, List<Long> recipients)
    {
    }

    /** One row of the table: the event, the type it becomes, and how to read the people it goes to. */
    private record Rule<E>(Class<E> eventType, NotificationType type,
                           BiFunction<E, NotificationType, Optional<Delivery>> delivery)
    {
    }

    private final TicketRepository tickets;
    private final EscalationRepository escalations;
    private final UserRepository users;

    /** E9-S2: event → notification type → who. Read it top to bottom. */
    private final List<Rule<?>> rules = List.<Rule<?>>of(
            rule(AzureWorkItemCreatedEvent.class, NotificationType.WORK_ITEM_CREATED, this::workItemCreated),
            rule(SreResolvedEvent.class, NotificationType.SRE_RESOLVED, this::sreResolved),
            rule(SlaAtRiskEvent.class, NotificationType.SLA_WARNING, this::slaAtRisk),
            rule(SlaBreachedEvent.class, NotificationType.SLA_BREACHED, this::slaBreached),
            rule(IncidentCreatedEvent.class, NotificationType.INCIDENT_STARTED, this::incidentCreated),
            rule(GuidePublishedEvent.class, NotificationType.GUIDE_UPDATED, this::guidePublished));

    /**
     * What this event tells and to whom. Empty when it tells nobody: no rule for that event, a ticket with no agent,
     * or no active agent to hear it.
     */
    public Optional<Delivery> deliveryFor(Object event)
    {
        return rules.stream()
                .filter(rule -> rule.eventType().isInstance(event))
                .findFirst()
                .flatMap(rule -> deliver(rule, event))
                .filter(delivery -> !delivery.recipients().isEmpty());
    }

    // ---- one ticket's agent ----

    /**
     * E5-S3: the ticket's Azure DevOps work item exists. An incident's work item is not a ticket's, and the incident
     * starting has a notification of its own (INCIDENT_STARTED), so it tells nobody here.
     */
    private Optional<Delivery> workItemCreated(AzureWorkItemCreatedEvent event, NotificationType type)
    {
        if (event.aggregateType() != OutboxAggregate.TICKET) {
            return Optional.empty();
        }
        return ticket(type, event.aggregateId(),
                "Work item " + event.workItemId() + " created for #" + event.aggregateId(),
                "Azure DevOps has it in state " + event.state() + ".");
    }

    /** E5-S4: SRE resolved the work item. The agent calls the customer and confirms the fix. */
    private Optional<Delivery> sreResolved(SreResolvedEvent event, NotificationType type)
    {
        return ticket(type, event.ticketNumber(),
                "SRE resolved #" + event.ticketNumber() + ": call the customer to confirm",
                event.rcaSummary() == null
                        ? "Work item " + event.workItemId() + " is Resolved in Azure DevOps."
                        : event.rcaSummary());
    }

    /** E3-S3: the ticket crossed the warning line. */
    private Optional<Delivery> slaAtRisk(SlaAtRiskEvent event, NotificationType type)
    {
        return ticket(type, event.ticketNumber(), "SLA warning on #" + event.ticketNumber(),
                event.percentUsed() + "% of the SLA target is used.");
    }

    /** E3-S3: the ticket used up its SLA target. */
    private Optional<Delivery> slaBreached(SlaBreachedEvent event, NotificationType type)
    {
        return ticket(type, event.ticketNumber(), "SLA breached on #" + event.ticketNumber(),
                "The SLA target is used up (" + event.percentUsed() + "%).");
    }

    // ---- every active agent ----

    /** E6-S3: a known incident started, whether the monitor grouped it or an agent opened it by hand. */
    private Optional<Delivery> incidentCreated(IncidentCreatedEvent event, NotificationType type)
    {
        String what = event.title() == null ? event.errorCode() + " on " + event.platform() : event.title();
        return agents(NotificationMessage
                .forIncident(type, event.incidentId(), "Incident started: " + what,
                        "Affected customers so far: " + event.affectedCustomerCount() + ".")
                .causedBy(event.causedById()));
    }

    /**
     * E7-S7: a new guide version went live. Only a Reviewer publishes a guide (or the job, which has no user), so no
     * agent is ever the one who caused it.
     */
    private Optional<Delivery> guidePublished(GuidePublishedEvent event, NotificationType type)
    {
        return agents(NotificationMessage.forGuide(type, event.guideId(),
                "Guide updated: " + event.title() + " v" + event.versionNumber(),
                "The new version is live; agents see it from now on."));
    }

    // ---- who ----

    /** Tells the ticket's agent, or nobody when the ticket is unknown or has no agent. */
    private Optional<Delivery> ticket(NotificationType type, Long ticketNumber, String title, String body)
    {
        List<Long> agent = ticketAgent(ticketNumber);
        return agent.isEmpty() ? Optional.empty()
                : Optional.of(new Delivery(NotificationMessage.forTicket(type, ticketNumber, title, body), agent));
    }

    /** Tells every active agent; the service leaves out the one who caused the event. */
    private Optional<Delivery> agents(NotificationMessage message)
    {
        List<Long> active = users.findActiveIdsByRole(Role.AGENT);
        return active.isEmpty() ? Optional.empty() : Optional.of(new Delivery(message, active));
    }

    /**
     * The agent who owns this ticket: the one it is assigned to, else the one who escalated it to SRE. Empty when the
     * ticket does not exist, or has neither.
     */
    private List<Long> ticketAgent(Long ticketNumber)
    {
        Ticket ticket = tickets.findByTicketNumber(ticketNumber).orElse(null);
        if (ticket == null) {
            return List.of();
        }
        if (ticket.getAssignedAgent() != null) {
            return List.of(ticket.getAssignedAgent().getId());
        }
        // A system escalation has no escalatedBy (E6-S4): then there is nobody to tell.
        return escalations.findByTicketId(ticket.getId())
                .map(Escalation::getEscalatedBy)
                .map(User::getId)
                .map(id -> List.of(id))
                .orElse(List.of());
    }

    private static <E> Rule<E> rule(Class<E> eventType, NotificationType type,
                                    BiFunction<E, NotificationType, Optional<Delivery>> delivery)
    {
        return new Rule<>(eventType, type, delivery);
    }

    private static <E> Optional<Delivery> deliver(Rule<E> rule, Object event)
    {
        return rule.delivery().apply(rule.eventType().cast(event), rule.type());
    }
}
