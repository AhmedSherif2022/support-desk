package com.supportdesk.azure.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.azure.dto.AzureWorkItemEvent;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.enums.AzureState;
import com.supportdesk.azure.event.SreResolvedEvent;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.entity.IncidentTicket;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.StepActor;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.enums.TicketStep;
import com.supportdesk.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * E5-S4: applies one Azure change to the portal. The order is fixed by the hand-off:
 * <ol>
 *   <li>reject unknown work items and log them;</li>
 *   <li>skip events whose revision is not newer than the stored one;</li>
 *   <li>map the state ({@link AzureStateMapper});</li>
 *   <li>audit AZURE_WEBHOOK_RECEIVED;</li>
 *   <li>for an incident work item, update every linked ticket.</li>
 * </ol>
 * One transaction per event, so a half-applied change never stays in the database.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AzureEventProcessor
{
    public enum Result
    {
        PROCESSED,
        IGNORED_OLD_REVISION,
        UNKNOWN_WORK_ITEM
    }

    private final EscalationRepository escalationRepository;
    private final IncidentRepository incidentRepository;
    private final IncidentTicketRepository incidentTicketRepository;
    private final AzureStateMapper stateMapper;
    private final TicketService ticketService;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** @param source WEBHOOK or RECONCILIATION (only goes into the audit row) */
    @Transactional
    public Result process(AzureWorkItemEvent event, String source)
    {
        Optional<Incident> incident = incidentRepository.findByWorkItemId(event.workItemId());
        List<Escalation> escalations = escalationRepository.findAllByWorkItemId(event.workItemId());

        // 1. unknown work item
        if (incident.isEmpty() && escalations.isEmpty()) {
            log.warn("Rejected Azure event for unknown work item {} (revision {}, source {})",
                    event.workItemId(), event.revision(), source);
            return Result.UNKNOWN_WORK_ITEM;
        }

        // 2. older (or repeated) revision
        Integer stored = incident.isPresent() ? incident.get().getAzureRevision() : escalations.get(0).getAzureRevision();
        if (stored != null && event.revision() <= stored) {
            return Result.IGNORED_OLD_REVISION;
        }

        // 3. map the state
        Optional<AzureState> state = AzureState.parse(event.state());
        Instant now = clock.instant();

        // 5 (first, so the data is ready). Everything that shares this work item: its escalations, and for an incident
        // work item also every ticket grouped into the incident.
        Map<Long, Ticket> tickets = new LinkedHashMap<>();
        for (Escalation escalation : escalations) {
            escalation.applyAzureChange(event.state(), event.revision(), event.owner(), event.publicComment(),
                    event.rcaSummary(), now);
            tickets.put(escalation.getTicket().getId(), escalation.getTicket());
        }
        incident.ifPresent(i -> {
            i.applyAzureChange(event.state(), event.revision());
            for (IncidentTicket link : incidentTicketRepository.findByIncidentIdOrderByLinkedAtAscIdAsc(i.getId())) {
                tickets.putIfAbsent(link.getTicket().getId(), link.getTicket());
            }
        });

        state.ifPresent(s -> tickets.values().forEach(ticket -> moveTicket(ticket, s, event)));

        // 4. audit: one row for the incident (if any) and one per ticket touched
        incident.ifPresent(i -> audit("INCIDENT", String.valueOf(i.getId()), event, source));
        tickets.values().forEach(t -> audit("TICKET", String.valueOf(t.getTicketNumber()), event, source));
        return Result.PROCESSED;
    }

    /**
     * Each mapped step runs only when the ticket is where the step starts, so a repeated or out-of-order event never
     * throws and never moves a ticket twice (Active then Assigned = one SRE_ACCEPTS).
     */
    private void moveTicket(Ticket ticket, AzureState state, AzureWorkItemEvent event)
    {
        String reason = "Azure DevOps work item " + event.workItemId() + " is " + event.state();
        TicketStatus before = ticket.getStatus();

        // Resolved before we ever saw Active (missed hook): accept first, then fix.
        if (state == AzureState.RESOLVED && ticket.getStatus() == TicketStatus.ESCALATED) {
            ticketService.applyStep(ticket, TicketStep.SRE_ACCEPTS, StepActor.SYSTEM, null, reason);
        }
        for (TicketStep step : stateMapper.stepsFor(state)) {
            if (ticket.getStatus() == step.getFrom()) {
                ticketService.applyStep(ticket, step, StepActor.SYSTEM, null, reason);
            }
        }
        if (ticket.getStatus() == TicketStatus.IN_REVIEW && before != TicketStatus.IN_REVIEW) {
            String rca = escalationRepository.findByTicketId(ticket.getId()).map(Escalation::getRcaSummary).orElse(null);
            events.publishEvent(new SreResolvedEvent(ticket.getTicketNumber(), event.workItemId(), rca));
        }
    }

    private void audit(String entity, String entityId, AzureWorkItemEvent event, String source)
    {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("workItemId", event.workItemId());
        after.put("revision", event.revision());
        after.put("state", event.state());
        after.put("source", source);
        auditService.record(AuditAction.AZURE_WEBHOOK_RECEIVED, null, entity, entityId, null, after);
    }
}
