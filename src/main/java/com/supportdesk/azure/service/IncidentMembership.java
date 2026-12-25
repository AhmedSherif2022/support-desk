package com.supportdesk.azure.service;

import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * The incident a ticket follows, if any: grouped into it by the monitor (E6-S3) or escalated into it (E5-S2).
 * A ticket that follows an incident waits for the incident's fix: SRE is not asked about it on its own (E5-S6).
 */
@Service
@RequiredArgsConstructor
public class IncidentMembership
{
    private final EscalationRepository escalations;
    private final IncidentTicketRepository incidentTickets;

    @Transactional(readOnly = true)
    public Optional<Long> incidentOf(Long ticketId)
    {
        return escalations.findByTicketId(ticketId).map(Escalation::getIncidentId)
                .or(() -> incidentTickets.findIncidentIdByTicketId(ticketId));
    }

    /** The ones among {@code ticketIds} that follow an incident, in two queries whatever the number of tickets. */
    @Transactional(readOnly = true)
    public Set<Long> ticketsInIncidents(Collection<Long> ticketIds)
    {
        if (ticketIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> inIncident = new HashSet<>(incidentTickets.findTicketIdsIn(ticketIds));
        inIncident.addAll(escalations.findTicketIdsInIncidents(ticketIds));
        return inIncident;
    }

    /**
     * The ones among these Escalated tickets that SRE does not have yet: a guide ended in Escalate and the agent has not
     * filled in the escalation dialog.
     */
    @Transactional(readOnly = true)
    public Set<Long> notSentToSre(Collection<Long> escalatedTicketIds)
    {
        Set<Long> waiting = new HashSet<>(escalatedTicketIds);
        if (!waiting.isEmpty()) {
            escalations.findTicketIdsIn(escalatedTicketIds).forEach(waiting::remove);
        }
        return waiting;
    }
}
