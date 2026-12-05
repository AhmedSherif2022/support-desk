package com.supportdesk.azure.service;

import com.supportdesk.azure.dto.SreDtos.SrePanelDto;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.repository.EscalationRepository;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** E5-S5: the read-only SRE panel. It only reads what Members 1 and 2 store; no control here changes Azure. */
@Service
@RequiredArgsConstructor
public class SrePanelService
{
    /** E5-S6: one request to SRE per ticket per hour. */
    static final Duration ASK_LIMIT = Duration.ofHours(1);

    private final TicketService ticketService;
    private final EscalationRepository escalations;
    private final IncidentMembership incidentMembership;
    private final Clock clock;

    @Transactional(readOnly = true)
    public SrePanelDto get(Long ticketNumber)
    {
        Ticket ticket = ticketService.getEntity(ticketNumber);
        return panelFor(ticket, escalationOf(ticket));
    }

    Escalation escalationOf(Ticket ticket)
    {
        return escalations.findByTicketId(ticket.getId())
                .orElseThrow(() -> new ApiException(ErrorCode.ESCALATION_NOT_FOUND));
    }

    SrePanelDto panelFor(Ticket ticket, Escalation escalation)
    {
        Long incidentId = incidentMembership.incidentOf(ticket.getId()).orElse(null);
        Instant askAgainAt = askAgainAt(escalation);
        boolean waiting = askAgainAt != null && clock.instant().isBefore(askAgainAt);
        boolean canAsk = ticket.getStatus() == TicketStatus.WITH_SRE && incidentId == null && !waiting;
        return new SrePanelDto(ticket.displayNumber(), ticket.getStatus(), escalation.getWorkItemId(),
                escalation.getSyncStatus(), escalation.getSyncStatus().getLabel(), escalation.getAzureRevision(),
                escalation.getAzureState(), incidentId, escalation.getSreOwner(), escalation.getLatestPublicUpdate(),
                escalation.getReason(), escalation.getUrgency(), escalation.getRcaSummary(),
                escalation.getLastUpdateRequestedAt(), canAsk, waiting ? askAgainAt : null,
                ticket.getStatus() == TicketStatus.IN_REVIEW);
    }

    /** The earliest time SRE may be asked again; null when never asked. */
    static Instant askAgainAt(Escalation escalation)
    {
        return escalation.getLastUpdateRequestedAt() == null ? null : escalation.getLastUpdateRequestedAt().plus(ASK_LIMIT);
    }
}
