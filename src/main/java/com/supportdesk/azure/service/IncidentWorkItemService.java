package com.supportdesk.azure.service;

import com.supportdesk.azure.client.AzureDevOpsClient.WorkItem;
import com.supportdesk.azure.client.AzureDevOpsClient.WorkItemRequest;
import com.supportdesk.azure.config.AzureDevOpsProperties;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.enums.OutboxAggregate;
import com.supportdesk.azure.event.AzureWorkItemCreatedEvent;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.health.enums.BankService;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.enums.IncidentStatus;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * E5-S2: a ticket escalated while an incident is open on the same service and error code does not get its own work
 * item. It joins the incident's work item. The incident's work item is created once, through Member 1's outbox, with
 * the key INCIDENT-&lt;id&gt;.
 */
@Service
@RequiredArgsConstructor
public class IncidentWorkItemService
{
    private static final Set<String> FINISHED = Set.of("resolved", "closed", "done");

    private final IncidentRepository incidentRepository;
    private final IncidentTicketRepository incidentTicketRepository;
    private final EscalationRepository escalationRepository;
    private final AzureOutboxService outboxService;
    private final AzureDevOpsProperties props;
    private final Clock clock;

    /**
     * Called by EscalationService.escalate, inside its transaction. Links the escalation to the open incident and
     * queues the incident's work item if it has none yet. Empty = no open incident: the normal TICKET-n flow goes on.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Incident> joinOpenIncident(Ticket ticket, Escalation escalation)
    {
        Optional<Incident> open = openIncidentFor(ticket);
        open.ifPresent(incident -> {
            escalation.joinIncident(incident.getId(), incident.getWorkItemId(), incident.getAzureState(),
                    incident.getAzureRevision(), clock.instant());
            queueWorkItemIfMissing(incident);
        });
        return open;
    }

    /** The open incident on the ticket's service and error code, the one an escalation would join (E5-S2). */
    @Transactional(readOnly = true)
    public Optional<Incident> openIncidentFor(Ticket ticket)
    {
        // Already grouped into an open incident: that one, whatever code the ticket itself carries.
        Optional<Incident> own = incidentTicketRepository.findIncidentIdByTicketId(ticket.getId())
                .flatMap(incidentRepository::findById)
                .filter(IncidentWorkItemService::joinable);
        if (own.isPresent()) {
            return own;
        }
        String errorCode = ticket.customerErrorCode();        // null when only the category default is known
        if (errorCode == null) {
            return Optional.empty();
        }
        return incidentRepository.findFirstByServiceAndErrorCodeAndStatusOrderByIdAsc(
                BankService.forCategory(ticket.getCategory()), errorCode, IncidentStatus.OPEN)   // AUTHENTICATION -> AUTH
                .filter(IncidentWorkItemService::joinable);
    }

    /**
     * An incident stays OPEN in the portal after SRE finished its work item. A ticket that joined then would wait for a
     * change that never comes, so it gets a work item of its own.
     */
    private static boolean joinable(Incident incident)
    {
        String state = incident.getAzureState();
        return incident.getStatus() == IncidentStatus.OPEN
                && (state == null || !FINISHED.contains(state.trim().toLowerCase(Locale.ROOT)));
    }

    /** One work item per incident: the outbox key INCIDENT-n is unique, so calling this twice is harmless. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueWorkItemIfMissing(Incident incident)
    {
        if (incident.getSyncStatus() != null || incident.getWorkItemId() != null) {
            return;
        }
        outboxService.queueWorkItem(OutboxAggregate.INCIDENT, incident.getId(), requestFor(incident));
        incident.markWorkItemQueued();
        incidentRepository.save(incident);
    }

    /** Azure accepted the incident's work item: save its number on the incident and on every ticket that joined. */
    @EventListener
    @Transactional
    public void onWorkItemCreated(AzureWorkItemCreatedEvent event)
    {
        if (event.aggregateType() != OutboxAggregate.INCIDENT) {
            return;
        }
        incidentRepository.findById(event.aggregateId()).ifPresent(incident -> {
            incident.markWorkItemSynced(event.workItemId(), event.state(), event.revision());
            WorkItem workItem = new WorkItem(event.workItemId(), event.state(), event.revision());
            for (Escalation escalation : escalationRepository.findByIncidentId(incident.getId())) {
                escalation.syncFromIncident(workItem, clock.instant());
            }
        });
    }

    /** What SRE gets for an incident: no ticket, customer or personal data, only the outage itself. */
    WorkItemRequest requestFor(Incident incident)
    {
        String key = "INCIDENT-" + incident.getId();
        String title = "[Incident " + incident.getId() + "] " + incident.getService() + " " + incident.getErrorCode()
                + " (" + incident.getPlatform() + ")";
        String html = "<h3>Incident grouped by the Support Desk portal</h3><table>"
                + row("Incident", String.valueOf(incident.getId()))
                + row("Incident URL", trimSlash(props.portalBaseUrl()) + "/incidents/" + incident.getId())
                + row("Service", incident.getService())
                + row("Platform", String.valueOf(incident.getPlatform()))
                + row("Error code", incident.getErrorCode())
                + row("Affected customers", String.valueOf(incident.getAffectedCustomerCount()))
                + row("First error", String.valueOf(incident.getFirstOccurredAt()))
                + row("Latest error", String.valueOf(incident.getLastOccurredAt()))
                + "</table><p>Every ticket linked to this incident follows this work item.</p>";
        List<String> tags = List.of("support-desk", "incident", "service:" + incident.getService(),
                "platform:" + incident.getPlatform());
        return new WorkItemRequest(key, title, html, 1, tags);
    }

    /** Same rule as the work item payload: the top category code (TRANSFERS, PAYMENTS ...). */
    static String serviceOf(Ticket ticket)
    {
        TicketCategory category = ticket.getCategory();
        return category.getParent() == null ? category.getCode() : category.getParent().getCode();
    }

    private static String row(String name, String value)
    {
        return "<tr><td><b>" + HtmlUtils.htmlEscape(name) + "</b></td><td>" + HtmlUtils.htmlEscape(value) + "</td></tr>";
    }

    private static String trimSlash(String url)
    {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
