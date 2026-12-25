package com.supportdesk.incident.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.entity.IncidentTicket;
import com.supportdesk.incident.enums.IncidentStatus;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.event.TicketCreatedEvent;
import com.supportdesk.ticket.repository.TicketRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A new ticket for an outage that already has an OPEN incident joins it right away, in the same transaction that
 * creates the ticket: the agent sees it CRITICAL and inside the incident at once, not a minute later.
 * <p>
 * Matching follows the grouping rules ({@link IncidentGroupingService}):
 * <ul>
 *   <li>a ticket the monitor created (AUTO_CREATED) matches on its error code + platform;</li>
 *   <li>a ticket an agent created (MANUAL) matches on its category's incident code (the default error code, or the
 *       category code) + platform.</li>
 * </ul>
 * The ticket keeps its origin, so reports still show who created it; the incident link shows it belongs to the outage.
 * Listens to {@link TicketCreatedEvent}, which both ticket paths publish, so the ticket package never depends on
 * incidents. Takes the grouping lock only when there is an incident to join.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OpenIncidentLinker
{
    private final TicketRepository ticketRepository;
    private final IncidentRepository incidentRepository;
    private final IncidentTicketRepository incidentTicketRepository;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final Clock clock;


    @EventListener
    @Transactional
    public void onTicketCreated(TicketCreatedEvent event)
    {
        ticketRepository.findById(event.ticketId()).ifPresent(this::linkIfOpenIncident);
    }

    /** @return the incident the ticket joined, empty when there is no OPEN incident for it */
    @Transactional
    public Optional<Incident> linkIfOpenIncident(Ticket ticket)
    {
        String code = incidentCodeOf(ticket);
        if (code == null || ticket.getPlatform() == null || !ticket.isOpen() || ticket.isTriage()) {   // E8-S1: never grouped
            return Optional.empty();
        }
        Optional<Incident> open = incidentRepository.findByErrorCodeAndPlatformAndStatus(code, ticket.getPlatform(),
                IncidentStatus.OPEN);
        if (open.isEmpty()) {
            return Optional.empty();
        }

        jdbc.execute("SELECT pg_advisory_xact_lock(" + IncidentGroupingService.GROUPING_LOCK_KEY + ")");
        if (incidentTicketRepository.findIncidentIdByTicketId(ticket.getId()).isPresent()) {
            return Optional.empty();                                   // already linked (by hand, or a grouping pass)
        }

        Incident incident = open.get();
        entityManager.refresh(incident);        // read before the lock: another ticket may have joined it meanwhile
        if (incident.getStatus() != IncidentStatus.OPEN) {
            return Optional.empty();
        }
        incidentTicketRepository.save(new IncidentTicket(incident, ticket, clock.instant()));
        ticket.raisePriorityToCritical();
        incidentTicketRepository.flush();
        int affected = incidentTicketRepository.countDistinctCustomers(incident.getId());
        var at = ticket.getCreatedAt() != null ? ticket.getCreatedAt() : clock.instant();
        incident.recordLinkedErrors(at, at, affected);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("incidentId", incident.getId());
        after.put("errorCode", incident.getErrorCode());
        after.put("platform", incident.getPlatform().name());
        after.put("affectedCustomerCount", affected);
        after.put("ticketNumbers", List.of(ticket.getTicketNumber()));
        after.put("linkedOnCreate", true);
        auditService.record(AuditAction.INCIDENT_TICKETS_LINKED, null, IncidentGroupingService.ENTITY,
                String.valueOf(incident.getId()), null, after);
        log.info("Ticket #{} joined open incident {} when it was created", ticket.getTicketNumber(), incident.getId());
        return Optional.of(incident);
    }

    private static String incidentCodeOf(Ticket ticket)
    {
        if (ticket.getOrigin() == TicketOrigin.MANUAL) {
            return ticket.getCategory() == null ? null : IncidentGroupingService.incidentCodeFor(ticket.getCategory());
        }
        return ticket.getErrorCode();
    }
}
