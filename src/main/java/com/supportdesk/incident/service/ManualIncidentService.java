package com.supportdesk.incident.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.health.enums.BankService;
import com.supportdesk.incident.dto.IncidentDtos.CreateIncidentRequest;
import com.supportdesk.incident.dto.IncidentDtos.IncidentDto;
import com.supportdesk.incident.dto.IncidentDtos.IncidentTicketDto;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.entity.IncidentTicket;
import com.supportdesk.incident.enums.IncidentStatus;
import com.supportdesk.incident.event.IncidentCreatedEvent;
import com.supportdesk.incident.exception.IncidentNotFoundException;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.monitor.entity.ErrorRule;
import com.supportdesk.monitor.repository.ErrorRuleRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import com.supportdesk.ticket.exception.TicketNotFoundException;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Incidents opened by hand. An agent can open an incident before the monitor job sees enough errors, and can add
 * tickets to any OPEN incident, manual or automatic.
 * <p>
 * The rules match the automatic incidents:
 * <ul>
 *   <li>One OPEN incident per error code and platform. A second one is refused (INCIDENT_ALREADY_OPEN) with the id of
 *       the open one, so the agent links tickets to it instead. The monitor job's later errors for the same code and
 *       platform join the manual incident.</li>
 *   <li>A linked ticket must be open, not in another incident, and becomes CRITICAL.</li>
 *   <li>Audited as INCIDENT_CREATED and INCIDENT_TICKETS_LINKED (entity INCIDENT), with the agent as the user.</li>
 * </ul>
 * It takes the same advisory lock as {@link IncidentGroupingService}, so a monitor run and an agent never open two
 * incidents for the same outage at the same moment.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManualIncidentService
{
    private final IncidentRepository incidentRepository;
    private final IncidentTicketRepository incidentTicketRepository;
    private final TicketRepository ticketRepository;
    private final TicketCategoryRepository categoryRepository;
    private final ErrorRuleRepository errorRuleRepository;
    private final CurrentUserService currentUserService;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ApplicationEventPublisher events;


    @Transactional
    public IncidentDto create(CreateIncidentRequest request)
    {
        jdbc.execute("SELECT pg_advisory_xact_lock(" + IncidentGroupingService.GROUPING_LOCK_KEY + ")");

        Target target = resolve(request);
        String errorCode = target.errorCode();
        String service = target.service();
        incidentRepository.findByErrorCodeAndPlatformAndStatus(errorCode, request.platform(), IncidentStatus.OPEN)
                .ifPresent(open -> {
                    throw new BusinessRuleException(ErrorCode.INCIDENT_ALREADY_OPEN, "Incident " + open.getId()
                            + " is already open for " + errorCode + " on " + request.platform()
                            + ". Add the tickets to it with POST /api/incidents/" + open.getId() + "/tickets.");
                });

        List<Ticket> tickets = loadLinkable(request.ticketNumbers());
        Instant now = clock.instant();
        Instant startedAt = request.startedAt() == null ? now : request.startedAt();
        User agent = currentUserService.getCurrentUserEntity();

        Incident incident = incidentRepository.save(Incident.manual(errorCode, request.platform(), service,
                request.title().trim(), blankToNull(request.description()), agent, startedAt, now));
        link(incident, tickets, now);

        Map<String, Object> after = auditDetails(incident, tickets);
        after.put("source", "MANUAL");
        after.put("title", incident.getTitle());
        auditService.recordForCurrentUser(AuditAction.INCIDENT_CREATED, IncidentGroupingService.ENTITY,
                String.valueOf(incident.getId()), null, after);
        log.info("Incident {} opened by hand by {} for {} on {} with {} tickets", incident.getId(),
                agent.getUsername(), errorCode, request.platform(), tickets.size());
        // E9-S2: the other agents hear it; the agent who opened it already knows.
        events.publishEvent(new IncidentCreatedEvent(incident.getId(), incident.getErrorCode(),
                incident.getPlatform(), incident.getService(), incident.getTitle(),
                incident.getAffectedCustomerCount(), agent.getId()));
        return IncidentDto.from(incident, tickets.size());
    }


    /**
     * Ends an outage: the incident becomes RESOLVED, so it no longer turns its Service health row DOWN and new tickets
     * no longer join it (a new burst can open a new incident). OPEN and SRE_FIXED incidents can be resolved. Linked
     * tickets are left as they are: each is still a customer to call back and close. Audited as INCIDENT_RESOLVED.
     */
    @Transactional
    public IncidentDto resolve(Long incidentId, String note)
    {
        jdbc.execute("SELECT pg_advisory_xact_lock(" + IncidentGroupingService.GROUPING_LOCK_KEY + ")");

        Incident incident = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new IncidentNotFoundException(incidentId));
        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            throw new BusinessRuleException(ErrorCode.INCIDENT_ALREADY_RESOLVED,
                    "Incident " + incidentId + " was already resolved at " + incident.getResolvedAt() + ".");
        }
        IncidentStatus before = incident.getStatus();
        incident.resolve(clock.instant());

        long tickets = incidentTicketRepository.countByIncidentId(incidentId);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("incidentId", incident.getId());
        after.put("errorCode", incident.getErrorCode());
        after.put("platform", incident.getPlatform().name());
        after.put("service", incident.getService());
        after.put("previousStatus", before.name());
        after.put("linkedTickets", tickets);
        after.put("note", blankToNull(note));
        auditService.recordForCurrentUser(AuditAction.INCIDENT_RESOLVED, IncidentGroupingService.ENTITY,
                String.valueOf(incident.getId()), Map.of("status", before.name()), after);
        log.info("Incident {} resolved by hand ({} linked tickets)", incident.getId(), tickets);
        return IncidentDto.from(incident, tickets);
    }


    @Transactional
    public List<IncidentTicketDto> linkTickets(Long incidentId, List<Long> ticketNumbers)
    {
        jdbc.execute("SELECT pg_advisory_xact_lock(" + IncidentGroupingService.GROUPING_LOCK_KEY + ")");

        Incident incident = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new IncidentNotFoundException(incidentId));
        if (incident.getStatus() != IncidentStatus.OPEN) {
            throw new BusinessRuleException(ErrorCode.INCIDENT_NOT_OPEN,
                    "Incident " + incidentId + " is " + incident.getStatus() + "; tickets can join only an OPEN incident.");
        }

        List<Ticket> tickets = loadLinkable(ticketNumbers);
        link(incident, tickets, clock.instant());
        auditService.recordForCurrentUser(AuditAction.INCIDENT_TICKETS_LINKED, IncidentGroupingService.ENTITY,
                String.valueOf(incident.getId()), null, auditDetails(incident, tickets));

        return incidentTicketRepository.findByIncidentIdOrderByLinkedAtAscIdAsc(incidentId).stream()
                .map(IncidentTicketDto::from)
                .toList();
    }


    /**
     * The incident's error code and service, so that new tickets of the same outage find it:
     * <ul>
     *   <li>with a category: the code is the one its tickets group under (its default error code, or the category
     *       code); a typed error code must be that same code;</li>
     *   <li>with only an error code: it must be a known code (an active error rule, a category's default error code,
     *       or a category code), otherwise nothing would ever join the incident.</li>
     * </ul>
     * The service, when not given, is the category's parent (e.g. LOGIN_FAILED under AUTH gives AUTH).
     */
    private Target resolve(CreateIncidentRequest request)
    {
        String typed = blankToNull(request.errorCode());
        typed = typed == null ? null : typed.toUpperCase(Locale.ROOT);
        String categoryCode = blankToNull(request.categoryCode());

        TicketCategory category;
        String code;
        if (categoryCode != null) {
            category = categoryRepository.findByCodeIgnoreCase(categoryCode).orElseThrow(() ->
                    new BusinessRuleException(ErrorCode.CATEGORY_NOT_FOUND, "Category " + categoryCode + " does not exist."));
            code = IncidentGroupingService.incidentCodeFor(category);
            if (typed != null && !typed.equals(code)) {
                throw new BusinessRuleException(ErrorCode.INCIDENT_CODE_MISMATCH, "Tickets in " + category.getCode()
                        + " group under " + code + ", not " + typed + ". Leave errorCode empty, or use " + code + ".");
            }
        } else if (typed != null) {
            code = typed;
            String known = typed;
            category = categoryForCode(typed).orElseThrow(() -> new BusinessRuleException(ErrorCode.UNKNOWN_INCIDENT_CODE,
                    "No error rule or category uses " + known + ", so no ticket would ever join this incident. "
                            + "Choose the category instead (categoryCode)."));
        } else {
            throw new BusinessRuleException(ErrorCode.INCIDENT_CODE_REQUIRED);
        }

        // The service panel's name: from the category when not given (LOGIN_FAILED → AUTH), and a typed alias is
        // mapped too (AUTHENTICATION → AUTH), so the incident turns the right Service health row DOWN.
        String service = blankToNull(request.service());
        service = service == null ? BankService.forCategory(category) : BankService.normalize(service);
        return new Target(code, service.length() <= 40 ? service : service.substring(0, 40));
    }

    /** The category behind a known error code: its error rule's, a category defaulting to it, or the category itself. */
    private Optional<TicketCategory> categoryForCode(String code)
    {
        return errorRuleRepository.findByErrorCodeAndActiveTrue(code).map(ErrorRule::getCategory)
                .or(() -> categoryRepository.findByDefaultErrorCodeIgnoreCase(code).stream().findFirst())
                .or(() -> categoryRepository.findByCodeIgnoreCase(code));
    }

    private record Target(String errorCode, String service)
    {
    }

    /** Every ticket exists, is open and is not in an incident yet. Duplicates in the list count once. */
    private List<Ticket> loadLinkable(List<Long> ticketNumbers)
    {
        if (ticketNumbers == null || ticketNumbers.isEmpty()) {
            return List.of();
        }
        List<Ticket> tickets = new ArrayList<>();
        for (Long number : new LinkedHashSet<>(ticketNumbers)) {
            Ticket ticket = ticketRepository.findByTicketNumber(number)
                    .orElseThrow(() -> new TicketNotFoundException(number));
            if (!ticket.isOpen()) {
                throw new BusinessRuleException(ErrorCode.TICKET_NOT_OPEN,
                        "Ticket #" + number + " is " + ticket.getStatus() + " and cannot join an incident.");
            }
            incidentTicketRepository.findIncidentIdByTicketId(ticket.getId()).ifPresent(other -> {
                throw new BusinessRuleException(ErrorCode.TICKET_IN_OTHER_INCIDENT,
                        "Ticket #" + number + " is already part of incident " + other + ".");
            });
            tickets.add(ticket);
        }
        return tickets;
    }

    private void link(Incident incident, List<Ticket> tickets, Instant now)
    {
        for (Ticket ticket : tickets) {
            incidentTicketRepository.save(new IncidentTicket(incident, ticket, now));
            ticket.raisePriorityToCritical();
        }
        incidentTicketRepository.flush();
        incident.updateAffectedCustomerCount(incidentTicketRepository.countDistinctCustomers(incident.getId()));
    }

    private static Map<String, Object> auditDetails(Incident incident, List<Ticket> tickets)
    {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("incidentId", incident.getId());
        after.put("errorCode", incident.getErrorCode());
        after.put("platform", incident.getPlatform().name());
        after.put("service", incident.getService());
        after.put("affectedCustomerCount", incident.getAffectedCustomerCount());
        after.put("ticketNumbers", tickets.stream().map(Ticket::getTicketNumber).toList());
        return after;
    }

    private static String blankToNull(String value)
    {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
