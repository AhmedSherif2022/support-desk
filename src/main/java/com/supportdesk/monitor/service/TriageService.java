package com.supportdesk.monitor.service;

import com.supportdesk.customer.enums.Platform;
import com.supportdesk.monitor.dto.TriageDtos.TriageGroupDto;
import com.supportdesk.monitor.dto.TriageDtos.TriageResponse;
import com.supportdesk.monitor.dto.TriageDtos.TriageTicketDto;
import com.supportdesk.monitor.entity.DetectedErrorEvent;
import com.supportdesk.monitor.repository.DetectedErrorEventRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * E8-S1: what waits in Triage. The monitor job opens a triage ticket for an error code with no rule
 * ({@link ErrorEventProcessor}); this lists the open ones grouped by code, so the Guide Admin maps each code to a rule
 * once (Member 2) instead of ticket by ticket.
 */
@Service
@RequiredArgsConstructor
public class TriageService
{
    private static final List<TicketStatus> CLOSED = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final TicketRepository tickets;
    private final DetectedErrorEventRepository events;

    /** GET /api/admin/triage */
    @Transactional(readOnly = true)
    public TriageResponse list()
    {
        List<Ticket> open = tickets.findByTriageTrueAndStatusNotInOrderByCreatedAtAsc(CLOSED);
        Map<Long, List<DetectedErrorEvent>> eventsByTicket = open.isEmpty() ? Map.of()
                : events.findByTicketIdIn(open.stream().map(Ticket::getId).toList()).stream()
                        .collect(Collectors.groupingBy(e -> e.getTicket().getId()));

        Map<String, List<Ticket>> byCode = new LinkedHashMap<>();
        for (Ticket ticket : open) {
            byCode.computeIfAbsent(ticket.getErrorCode(), code -> new ArrayList<>()).add(ticket);
        }
        List<TriageGroupDto> groups = byCode.entrySet().stream()
                .map(entry -> group(entry.getKey(), entry.getValue(), eventsByTicket))
                .sorted(Comparator.comparingInt(TriageGroupDto::ticketCount).reversed()
                        .thenComparing(TriageGroupDto::lastSeen, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        return new TriageResponse(open.size(), groups);
    }

    private static TriageGroupDto group(String code, List<Ticket> groupTickets,
                                        Map<Long, List<DetectedErrorEvent>> eventsByTicket)
    {
        List<DetectedErrorEvent> rows = groupTickets.stream()
                .flatMap(t -> eventsByTicket.getOrDefault(t.getId(), List.of()).stream())
                .sorted(Comparator.comparing(DetectedErrorEvent::getOccurredAt))
                .toList();
        Set<Platform> platforms = EnumSet.noneOf(Platform.class);
        groupTickets.stream().map(Ticket::getPlatform).filter(Objects::nonNull).forEach(platforms::add);
        Set<String> services = rows.stream().map(DetectedErrorEvent::getService).filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));
        Instant firstSeen = rows.isEmpty() ? groupTickets.get(0).getCreatedAt() : rows.get(0).getOccurredAt();
        Instant lastSeen = rows.isEmpty() ? groupTickets.get(groupTickets.size() - 1).getCreatedAt()
                : rows.get(rows.size() - 1).getOccurredAt();
        String sample = rows.isEmpty() ? null : rows.get(rows.size() - 1).getMessage();
        int customers = (int) groupTickets.stream().map(t -> t.getCustomer().getId()).distinct().count();

        List<TriageTicketDto> ticketDtos = groupTickets.stream()
                .map(t -> new TriageTicketDto(t.displayNumber(), t.getCustomer().getCif(),
                        t.getCustomer().getFullName(), t.getPlatform(), t.getStatus(), t.getCreatedAt()))
                .toList();
        return new TriageGroupDto(code, groupTickets.size(), customers, rows.size(), platforms, firstSeen, lastSeen,
                sample, services, ticketDtos);
    }
}
