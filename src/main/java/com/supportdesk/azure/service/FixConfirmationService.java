package com.supportdesk.azure.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.enums.OutboxAggregate;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketStep;
import com.supportdesk.ticket.event.TicketStatusChangedEvent;
import com.supportdesk.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * E5-S7: the agent calls the customer and confirms the SRE fix, through the review steps the agent may take
 * (POST /api/review/tickets/{number}/steps). Listening to the step keeps one path for the agent and the Reviewer:
 * <ul>
 *   <li>REVIEWER_APPROVES (confirmed): the ticket is Resolved and the SLA stops; audited FIX_CONFIRMED.</li>
 *   <li>REVIEWER_REJECTS (still not working): the ticket is Reopened and a reopen comment goes to the work item;
 *       audited FIX_REJECTED. The ticket waits Reopened until SRE reopens the work item in Azure, whose webhook moves
 *       it back to With SRE (FIX_FAILED, Member 2's mapping). Moving it here would be undone: the work item is still
 *       Resolved in Azure, and its next revision would send the ticket straight back to In Review.</li>
 * </ul>
 * Runs inside the step's transaction, so the comment and the audit commit with it or not at all.
 */
@Service
@RequiredArgsConstructor
public class FixConfirmationService
{
    private final TicketService ticketService;
    private final EscalationRepository escalations;
    private final IncidentMembership incidentMembership;
    private final IncidentRepository incidents;
    private final AzureOutboxService outboxService;
    private final AuditService auditService;

    @EventListener
    public void onStatusChanged(TicketStatusChangedEvent event)
    {
        if (event.step() == TicketStep.REVIEWER_APPROVES) {
            audit(AuditAction.FIX_CONFIRMED, event, null);
        } else if (event.step() == TicketStep.REVIEWER_REJECTS) {
            rejected(event);
        }
    }

    private void rejected(TicketStatusChangedEvent event)
    {
        Ticket ticket = ticketService.getEntity(event.ticketNumber());
        Optional<WorkItemOwner> owner = workItemOwner(ticket);
        audit(AuditAction.FIX_REJECTED, event, owner.isPresent());
        if (owner.isEmpty()) {
            return;                       // no SRE work item to tell
        }
        String reason = PersonalDataScrubber.scrub(event.reason(), ticket.getCustomer());
        outboxService.queueComment(owner.get().aggregate(), owner.get().id(), "Reopened by the support desk: the "
                + "customer reports the fix did not work (ticket " + ticket.displayNumber() + "). " + reason);
    }

    /** The work item to comment on: the ticket's own, or the incident's it follows (only once that one was queued). */
    private Optional<WorkItemOwner> workItemOwner(Ticket ticket)
    {
        Optional<Escalation> escalation = escalations.findByTicketId(ticket.getId());
        if (escalation.isPresent() && escalation.get().getIncidentId() == null) {
            return Optional.of(new WorkItemOwner(OutboxAggregate.TICKET, ticket.getId()));
        }
        return incidentMembership.incidentOf(ticket.getId())
                .flatMap(incidents::findById)
                .filter(incident -> incident.getSyncStatus() != null)
                .map(incident -> new WorkItemOwner(OutboxAggregate.INCIDENT, incident.getId()));
    }

    private void audit(AuditAction action, TicketStatusChangedEvent event, Boolean sentToSre)
    {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("step", event.step().name());
        if (event.reason() != null) {
            after.put("reason", event.reason());
        }
        if (sentToSre != null) {
            after.put("sentToSre", sentToSre);
        }
        auditService.recordForCurrentUser(action, "TICKET", String.valueOf(event.ticketNumber()), null, after);
    }

    private record WorkItemOwner(OutboxAggregate aggregate, Long id)
    {
    }
}
