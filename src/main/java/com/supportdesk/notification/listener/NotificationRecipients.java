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
import com.supportdesk.auth.service.TeamService;
import com.supportdesk.azure.event.SreUpdateRequestedEvent;
import com.supportdesk.customer.event.SearchRateLimitedEvent;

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
    private final TeamService teams;

    /** E9-S2: event → notification type → who. Read it top to bottom. */
    private final List<Rule<?>> rules = List.<Rule<?>>of(
            rule(AzureWorkItemCreatedEvent.class, NotificationType.WORK_ITEM_CREATED, this::workItemCreated),
            rule(SreResolvedEvent.class, NotificationType.SRE_RESOLVED, this::sreResolved),
            rule(SlaAtRiskEvent.class, NotificationType.SLA_WARNING, this::slaAtRisk),
            rule(SlaBreachedEvent.class, NotificationType.SLA_BREACHED, this::slaBreached),
            rule(IncidentCreatedEvent.class, NotificationType.INCIDENT_STARTED, this::incidentCreated),
            rule(GuidePublishedEvent.class, NotificationType.GUIDE_UPDATED, this::guidePublished),
            rule(SlaBreachedEvent.class, NotificationType.SLA_BREACHED, this::slaBreachedForLeader),
            rule(SreUpdateRequestedEvent.class, NotificationType.SRE_UPDATE_REQUESTED, this::sreUpdateRequested),
            rule(SearchRateLimitedEvent.class, NotificationType.SEARCH_RATE_LIMITED, this::searchRateLimited));
    /**
     * What this event tells and to whom. Empty when it tells nobody: no rule for that event, a ticket with no agent,
     * or no active agent to hear it.
     */
    public List<Delivery> deliveriesFor(Object event)
    {
        return rules.stream()
                .filter(rule -> rule.eventType().isInstance(event))
                .map(rule -> deliver(rule, event))
                .flatMap(Optional::stream)
                .filter(delivery -> !delivery.recipients().isEmpty())
                .toList();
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
        // The outbox knows the ticket by its database id, not by the number people see.
        return tickets.findById(event.aggregateId()).flatMap(found -> ticket(type, found.getTicketNumber(),
                "Work item " + event.workItemId() + " created for #" + found.getTicketNumber(),
                "Azure DevOps has it in state " + event.state() + "."));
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


    // ---- the Team Leader ----

    /** E9-S1: the leader of the ticket's agent hears about the breach too, with the agent's name. */
    private Optional<Delivery> slaBreachedForLeader(SlaBreachedEvent event, NotificationType type)
    {
        return ticketAgent(event.ticketNumber()).stream().findFirst()
                .flatMap(agentId -> leaderOf(agentId, NotificationMessage.forTicket(type, event.ticketNumber(),
                        "Team SLA breached on #" + event.ticketNumber(),
                        nameOf(agentId) + "'s ticket used up its SLA target (" + event.percentUsed() + "%).")));
    }

    /** E5-S6: an agent asked SRE for an update. */
    private Optional<Delivery> sreUpdateRequested(SreUpdateRequestedEvent event, NotificationType type)
    {
        return leaderOf(event.requestedById(), NotificationMessage
                .forTicket(type, event.ticketNumber(),
                        "SRE update requested on #" + event.ticketNumber(),
                        nameOf(event.requestedById()) + " asked SRE for an update on work item "
                                + event.workItemId() + ".")
                .causedBy(event.requestedById()));
    }

    /** E1-S4: an agent's customer search was blocked. */
    private Optional<Delivery> searchRateLimited(SearchRateLimitedEvent event, NotificationType type)
    {
        return leaderOf(event.agentId(), NotificationMessage.of(type,
                "Search limit reached: " + nameOf(event.agentId()),
                "Customer search was blocked after " + event.maxSearches() + " searches in "
                        + event.window().toMinutes() + " minutes."));
    }

    private Optional<Delivery> leaderOf(Long agentId, NotificationMessage message)
    {
        return teams.teamLeaderOf(agentId).map(leader -> new Delivery(message, List.of(leader)));
    }

    private String nameOf(Long userId)
    {
        return users.findById(userId).map(User::getFullName).orElse("An agent");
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
