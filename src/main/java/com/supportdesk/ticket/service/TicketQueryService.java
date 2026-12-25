package com.supportdesk.ticket.service;

import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.azure.service.IncidentMembership;
import com.supportdesk.guide.service.GuideMatcher;
import com.supportdesk.ticket.dto.OpenByCategoryResponse;
import com.supportdesk.ticket.enums.NextAction;
import com.supportdesk.ticket.enums.QueueChip;
import com.supportdesk.ticket.enums.QueueSort;
import com.supportdesk.ticket.dto.QueueResponse;
import com.supportdesk.ticket.dto.QueueTicketResponse;
import com.supportdesk.ticket.enums.SlaState;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import com.supportdesk.ticket.repository.TicketRepository;
import com.supportdesk.ticket.dto.SlaSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The home queue (E3-S4): open tickets in risk or priority order, with a count for every chip in the same call.
 */
@Service
@RequiredArgsConstructor
public class TicketQueryService
{
    private static final List<TicketStatus> CLOSED_STATUSES = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final TicketRepository tickets;
    private final TicketCategoryRepository categoryRepository;
    private final CurrentUserService currentUserService;
    private final SlaService slaService;
    private final GuideMatcher guideMatcher;
    private final IncidentMembership incidentMembership;

    @Transactional(readOnly = true)
    public OpenByCategoryResponse openByCategory()
    {
        Long agentId = currentUserService.getCurrentUserId();
        List<OpenByCategoryResponse.CategoryCount> categories = categoryRepository
                .countOpenByParentCategoryForAgent(agentId, CLOSED_STATUSES)
                .stream()
                .map(row -> new OpenByCategoryResponse.CategoryCount(row.getCode(), row.getName(), row.getOpenCount()))
                .toList();
        long totalOpen = categories.stream().mapToLong(OpenByCategoryResponse.CategoryCount::openCount).sum();
        return new OpenByCategoryResponse(categories, totalOpen);
    }

    @Transactional(readOnly = true)
    public QueueResponse queue(QueueChip chip, QueueSort sort)
    {
        QueueChip selected = chip == null ? QueueChip.ALL : chip;
        QueueSort order = sort == null ? QueueSort.SLA : sort;
        Instant now = slaService.now();
        Predicate<Ticket> hasGuide = guideMatcher.loadAvailability();
        // E8-S1: tickets waiting in Triage are the Guide Admin's until a rule classifies them.
        List<Ticket> openTickets = tickets.findByStatusNotIn(CLOSED_STATUSES).stream()
                .filter(ticket -> !ticket.isTriage())
                .toList();
        // E5-S6: a With SRE ticket that follows an incident is never offered Ask SRE for update.
        Set<Long> inIncident = incidentMembership.ticketsInIncidents(openTickets.stream()
                .filter(ticket -> ticket.getStatus() == TicketStatus.WITH_SRE).map(Ticket::getId).toList());
        Set<Long> notSentToSre = incidentMembership.notSentToSre(openTickets.stream()
                .filter(ticket -> ticket.getStatus() == TicketStatus.ESCALATED).map(Ticket::getId).toList());
        List<QueueTicketResponse> open = openTickets.stream()
                .map(ticket -> toResponse(ticket, now, hasGuide.test(ticket), inIncident.contains(ticket.getId()),
                        notSentToSre.contains(ticket.getId())))
                .sorted(order(order))
                .toList();

        List<QueueTicketResponse> visible = open.stream()
                .filter(ticket -> matches(selected, ticket))
                .toList();

        return new QueueResponse(selected, counts(open), visible);
    }

    private QueueTicketResponse toResponse(Ticket ticket, Instant now, boolean guideAvailable, boolean inIncident,
                                           boolean notSentToSre)
    {
        SlaSnapshot snapshot = slaService.evaluate(ticket, now);
        NextAction next = NextAction.resolve(ticket.getStatus(), snapshot.state(), guideAvailable, inIncident, notSentToSre);
        return new QueueTicketResponse(
                ticket.getId(),
                ticket.displayNumber(),
                ticket.getTitle(),
                ticket.getCustomer() == null ? null : ticket.getCustomer().getCif(),
                ticket.getCustomer() == null ? null : ticket.getCustomer().getFullName(),
                ticket.getCustomer() == null ? null : ticket.getCustomer().getSegment(),
                ticket.getCategory() == null ? null : ticket.getCategory().fullName(),
                ticket.getPlatform(),
                ticket.getErrorCode(),
                ticket.getOrigin(),
                ticket.getPriority(),
                ticket.getStatus(),
                ticket.getAssignedAgent() == null ? null : ticket.getAssignedAgent().getFullName(),
                snapshot.state(),
                snapshot.label(),
                ticket.getSlaDueAt(),
                snapshot.percentUsed(),
                snapshot.remaining().toSeconds(),
                snapshot.paused(),
                next,
                next == null ? null : next.label());
    }

    private static boolean matches(QueueChip chip, QueueTicketResponse ticket)
    {
        return chip.matches(ticket.slaState(), ticket.status(), ticket.origin());
    }

    private static Map<String, Long> counts(List<QueueTicketResponse> open)
    {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (QueueChip chip : QueueChip.values()) {
            counts.put(chip.name(), open.stream().filter(ticket -> matches(chip, ticket)).count());
        }
        return Collections.unmodifiableMap(counts);
    }

    /**
     * The comparator behind a sort option: SLA is {@link #riskOrder()}, PRIORITY is {@link #priorityOrder()}.
     */
    static Comparator<QueueTicketResponse> order(QueueSort sort)
    {
        return switch (sort) {
            case SLA -> riskOrder();
            case PRIORITY -> priorityOrder();
        };
    }

    /**
     * Paused tickets last (nothing to do yet); otherwise the highest percent used first, then the least time
     * left, then id.
     */
    static Comparator<QueueTicketResponse> riskOrder()
    {
        return QueueSort.riskOrder(
                QueueTicketResponse::paused,
                QueueTicketResponse::percentUsed,
                QueueTicketResponse::remainingSeconds,
                QueueTicketResponse::id);
    }

    /**
     * Paused tickets last; otherwise the most urgent priority first (CRITICAL, HIGH, MEDIUM, LOW: the reverse of
     * {@link TicketPriority}'s declared order), with ties inside a priority broken by {@link #riskOrder()}.
     */
    static Comparator<QueueTicketResponse> priorityOrder()
    {
        return QueueSort.priorityOrder(
                QueueTicketResponse::paused,
                QueueTicketResponse::priority,
                QueueTicketResponse::percentUsed,
                QueueTicketResponse::remainingSeconds,
                QueueTicketResponse::id);
    }
}
