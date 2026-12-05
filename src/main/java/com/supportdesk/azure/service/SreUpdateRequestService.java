package com.supportdesk.azure.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.azure.dto.SreDtos.SrePanelDto;
import com.supportdesk.azure.dto.SreDtos.SreUpdateRequest;
import com.supportdesk.azure.entity.Escalation;
import com.supportdesk.azure.enums.OutboxAggregate;
import com.supportdesk.azure.event.SreUpdateRequestedEvent;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.common.exception.RetryLaterException;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * E5-S6: the agent nudges SRE. Allowed while the ticket is With SRE and not part of an incident (an incident ticket
 * waits for the incident fix), once an hour. The comment goes through the outbox, so Azure being down never blocks it.
 */
@Service
@RequiredArgsConstructor
public class SreUpdateRequestService
{
    private final TicketService ticketService;
    private final SrePanelService panelService;
    private final IncidentMembership incidentMembership;
    private final AzureOutboxService outboxService;
    private final CurrentUserService currentUserService;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional   // the request time, the queued comment and SRE_UPDATE_REQUESTED commit together
    public SrePanelDto request(Long ticketNumber, SreUpdateRequest request)
    {
        Ticket ticket = ticketService.getEntity(ticketNumber);
        Escalation escalation = panelService.escalationOf(ticket);
        if (ticket.getStatus() != TicketStatus.WITH_SRE) {
            throw new BusinessRuleException(ErrorCode.SRE_UPDATE_NOT_ALLOWED,
                    "Ask SRE for an update only while SRE is working on the ticket (With SRE); it is "
                            + ticket.getStatus() + ".");
        }
        incidentMembership.incidentOf(ticket.getId()).ifPresent(incident -> {
            throw new BusinessRuleException(ErrorCode.SRE_UPDATE_NOT_ALLOWED,
                    "This ticket follows incident #" + incident + ": wait for the incident fix.");
        });
        Instant now = clock.instant();
        Instant askAgainAt = SrePanelService.askAgainAt(escalation);
        if (askAgainAt != null && now.isBefore(askAgainAt)) {
            long seconds = (Duration.between(now, askAgainAt).toMillis() + 999) / 1000;   // round up: never 0 while blocked
            long minutes = Math.max(1, (seconds + 59) / 60);
            throw new RetryLaterException(ErrorCode.SRE_UPDATE_TOO_SOON, "SRE was asked for an update less than an "
                    + "hour ago. You can ask again in " + minutes + (minutes == 1 ? " minute." : " minutes."),
                    askAgainAt, seconds);
        }

        User agent = currentUserService.getCurrentUserEntity();
        String note = request == null || request.note() == null || request.note().isBlank() ? null
                : PersonalDataScrubber.scrub(request.note().trim(), ticket.getCustomer());
        escalation.recordUpdateRequest(now);
        outboxService.queueComment(OutboxAggregate.TICKET, ticket.getId(), "The support desk asks for an update on "
                + "ticket " + ticket.displayNumber() + ": the customer is waiting." + (note == null ? "" : " Agent note: " + note));

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("workItemId", escalation.getWorkItemId());
        if (note != null) {
            after.put("note", note);
        }
        auditService.recordForCurrentUser(AuditAction.SRE_UPDATE_REQUESTED, "TICKET",
                String.valueOf(ticket.getTicketNumber()), null, after);
        events.publishEvent(new SreUpdateRequestedEvent(ticket.getTicketNumber(), escalation.getWorkItemId(),
                agent.getId(), now));
        return panelService.panelFor(ticket, escalation);
    }
}
