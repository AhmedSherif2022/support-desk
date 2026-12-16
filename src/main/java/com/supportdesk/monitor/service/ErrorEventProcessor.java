package com.supportdesk.monitor.service;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.monitor.entity.DetectedErrorEvent;
import com.supportdesk.monitor.entity.ErrorRule;
import com.supportdesk.monitor.enums.EventOutcome;
import com.supportdesk.monitor.event.AutoTicketCreatedEvent;
import com.supportdesk.ticket.entity.Ticket;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;


@Service
@RequiredArgsConstructor
public class ErrorEventProcessor
{
    private final ErrorRuleService ruleService;
    private final AutoTicketService autoTicketService;
    private final ApplicationEventPublisher events;
    private final IncidentTicketRepository incidentTicketRepository;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome process(DetectedErrorEvent event)
    {
        Instant now = clock.instant();


        Optional<ErrorRule> rule = ruleService.ruleFor(event.getErrorCode());
        Optional<Ticket> open = autoTicketService.findOpenDuplicate(event, now);

        // E8-S1: no rule → the ticket waits in Triage for the Guide Admin: not queued, not grouped, not escalated.
        // A repeat of the same code for the same customer joins the open ticket like any duplicate.
        if (rule.isEmpty()) {
            if (open.isPresent()) {
                autoTicketService.joinTimeline(open.get(), event);
                event.markProcessed(EventOutcome.DUPLICATE, open.get(), now);
                return EventOutcome.DUPLICATE;
            }
            Ticket triage = autoTicketService.createTriage(event, now);
            event.markProcessed(EventOutcome.UNKNOWN_CODE, triage, now);
            return EventOutcome.UNKNOWN_CODE;
        }


        if (open.isPresent()) {
            if (open.get().isTriage()) {
                autoTicketService.leaveTriage(open.get(), rule.get(), now);
            }
            autoTicketService.joinTimeline(open.get(), event);
            event.markProcessed(EventOutcome.DUPLICATE, open.get(), now);
            return EventOutcome.DUPLICATE;
        }


        Ticket ticket = autoTicketService.create(event, rule.get(), now);
        event.markProcessed(EventOutcome.CREATED, ticket, now);
        EventOutcome outcome = EventOutcome.CREATED;
        if (incidentTicketRepository.findIncidentIdByTicketId(ticket.getId()).isPresent()) {
            event.markGrouped();             // the new ticket joined an OPEN incident when it was created
            outcome = EventOutcome.GROUPED;
        }


        events.publishEvent(new AutoTicketCreatedEvent(ticket.getId(), event.getId(), event.getErrorCode(),
                event.getPlatform(), rule.get().isAutoEscalate(), event.getOccurredAt()));
        return outcome;
    }
}
