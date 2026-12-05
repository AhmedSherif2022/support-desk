package com.supportdesk.ticket.service;

import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.customer.service.CifFormat;
import com.supportdesk.ticket.dto.SlaSnapshot;
import com.supportdesk.ticket.dto.TicketListPageResponse;
import com.supportdesk.ticket.dto.TicketWorkspaceDtos.TicketListRow;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.QueueChip;
import com.supportdesk.ticket.enums.QueueSort;
import com.supportdesk.ticket.enums.TicketListView;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The agent's ticket list (E3-S7): their own tickets, filtered by status and chip, and searched by ticket number or CIF. */
@Service
@RequiredArgsConstructor
public class TicketListService
{
    private static final List<TicketStatus> CLOSED_STATUSES = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);
    private static final Set<String> ALLOWED_SORT_PROPERTIES = Set.of(
            "createdat", "ticketnumber", "priority", "status", "sladueat", "sla");

    private final TicketRepository ticketRepository;
    private final CurrentUserService currentUserService;
    private final SlaService slaService;

    @Transactional(readOnly = true)
    public TicketListPageResponse list(TicketListView view, QueueChip chip, String q, Pageable pageable)
    {
        validateSort(pageable.getSort());
        Long agentId = currentUserService.getCurrentUserId();
        Specification<Ticket> spec = Specification.<Ticket>where(
                        (root, query, cb) -> cb.equal(root.get("assignedAgent").get("id"), agentId))
                .and(status(view == null ? TicketListView.ALL : view))
                .and(search(q));

        List<Ticket> loadedTickets = ticketRepository.findAll(spec);
        Instant now = slaService.now();

        List<EvaluatedTicket> evaluatedTickets = loadedTickets.stream()
                .map(ticket -> {
                    SlaSnapshot snapshot = slaService.evaluate(ticket, now);
                    return new EvaluatedTicket(ticket, snapshot, toRow(ticket, snapshot));
                })
                .toList();

        Map<String, Long> chipCounts = counts(evaluatedTickets);

        QueueChip selectedChip = chip == null ? QueueChip.ALL : chip;
        List<EvaluatedTicket> visible = evaluatedTickets.stream()
                .filter(e -> selectedChip.matches(e.snapshot().state(), e.ticket().getStatus(), e.ticket().getOrigin()))
                .toList();

        Comparator<EvaluatedTicket> comparator = resolveComparator(pageable.getSort());
        List<TicketListRow> sortedRows = visible.stream()
                .sorted(comparator)
                .map(EvaluatedTicket::row)
                .toList();

        int totalItems = sortedRows.size();
        int pageSize = pageable.getPageSize();
        int pageNumber = pageable.getPageNumber();
        int fromIndex = pageNumber * pageSize;
        List<TicketListRow> pageContent;
        if (fromIndex >= totalItems) {
            pageContent = Collections.emptyList();
        } else {
            int toIndex = Math.min(fromIndex + pageSize, totalItems);
            pageContent = sortedRows.subList(fromIndex, toIndex);
        }

        Page<TicketListRow> page = new PageImpl<>(pageContent, pageable, totalItems);
        return TicketListPageResponse.of(page, chipCounts);
    }

    private void validateSort(Sort sort)
    {
        for (Sort.Order order : sort) {
            String prop = order.getProperty().toLowerCase();
            if (!ALLOWED_SORT_PROPERTIES.contains(prop)) {
                throw new ApiException(ErrorCode.REQUEST_ERROR, "Tickets cannot be sorted by " + order.getProperty() + ".");
            }
        }
    }

    private static Map<String, Long> counts(List<EvaluatedTicket> evaluatedTickets)
    {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (QueueChip c : QueueChip.values()) {
            counts.put(c.name(), evaluatedTickets.stream()
                    .filter(e -> c.matches(e.snapshot().state(), e.ticket().getStatus(), e.ticket().getOrigin()))
                    .count());
        }
        return Collections.unmodifiableMap(counts);
    }

    private Comparator<EvaluatedTicket> resolveComparator(Sort sort)
    {
        if (sort.isUnsorted()) {
            return closedAtBottom(openRiskOrder());
        }
        Comparator<EvaluatedTicket> composite = null;
        for (Sort.Order order : sort) {
            Comparator<EvaluatedTicket> comp = comparatorFor(order);
            composite = composite == null ? comp : composite.thenComparing(comp);
        }
        return composite != null ? composite : closedAtBottom(openRiskOrder());
    }

    private Comparator<EvaluatedTicket> comparatorFor(Sort.Order order)
    {
        String prop = order.getProperty().toLowerCase();
        return switch (prop) {
            case "sla" -> closedAtBottom(openRiskOrder());
            case "priority" -> closedAtBottom(openPriorityOrder());
            case "createdat" -> order.isAscending()
                    ? Comparator.comparing((EvaluatedTicket e) -> e.ticket().getCreatedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(e -> e.ticket().getId(), Comparator.nullsLast(Comparator.naturalOrder()))
                    : Comparator.comparing((EvaluatedTicket e) -> e.ticket().getCreatedAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparing(e -> e.ticket().getId(), Comparator.nullsLast(Comparator.reverseOrder()));
            case "ticketnumber" -> order.isAscending()
                    ? Comparator.comparing(e -> e.ticket().getTicketNumber())
                    : Comparator.comparing((EvaluatedTicket e) -> e.ticket().getTicketNumber()).reversed();
            case "status" -> order.isAscending()
                    ? Comparator.comparing(e -> e.ticket().getStatus())
                    : Comparator.comparing((EvaluatedTicket e) -> e.ticket().getStatus()).reversed();
            case "sladueat" -> order.isAscending()
                    ? Comparator.comparing(e -> e.ticket().getSlaDueAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                    : Comparator.comparing((EvaluatedTicket e) -> e.ticket().getSlaDueAt(), Comparator.nullsLast(Comparator.reverseOrder()));
            default -> closedAtBottom(openRiskOrder());
        };
    }

    static Comparator<EvaluatedTicket> openRiskOrder()
    {
        return QueueSort.riskOrder(
                e -> e.snapshot().paused(),
                e -> e.snapshot().percentUsed(),
                e -> e.snapshot().remaining().toSeconds(),
                e -> e.ticket().getId());
    }

    static Comparator<EvaluatedTicket> openPriorityOrder()
    {
        return QueueSort.priorityOrder(
                e -> e.snapshot().paused(),
                e -> e.ticket().getPriority(),
                e -> e.snapshot().percentUsed(),
                e -> e.snapshot().remaining().toSeconds(),
                e -> e.ticket().getId());
    }

    static Comparator<EvaluatedTicket> closedAtBottom(Comparator<EvaluatedTicket> openOrder)
    {
        Comparator<EvaluatedTicket> closedOrder = Comparator
                .comparing((EvaluatedTicket e) -> e.ticket().getCreatedAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(e -> e.ticket().getId(), Comparator.nullsLast(Comparator.reverseOrder()));

        return (a, b) -> {
            boolean aClosed = isClosed(a.ticket());
            boolean bClosed = isClosed(b.ticket());
            if (aClosed != bClosed) {
                return aClosed ? 1 : -1;
            }
            if (aClosed) {
                return closedOrder.compare(a, b);
            }
            return openOrder.compare(a, b);
        };
    }

    private static boolean isClosed(Ticket ticket)
    {
        return ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED;
    }

    private static Specification<Ticket> status(TicketListView view)
    {
        return switch (view) {
            case ALL -> null;
            case OPEN -> (root, query, cb) -> cb.not(root.get("status").in(CLOSED_STATUSES));
            case RESOLVED_CLOSED -> (root, query, cb) -> root.get("status").in(CLOSED_STATUSES);
        };
    }

    /**
     * "#2001" matches the ticket number only. A plain number ("2001", "100245") matches the ticket number
     * or the customer's CIF number (no "CIF-" needed). Anything else ("CIF-100245") matches the CIF.
     */
    static Specification<Ticket> search(String q)
    {
        if (q == null || q.isBlank()) {
            return null;
        }
        String text = q.trim();
        // TODO (E5 escalation): also match Azure DevOps work item numbers once tickets store them.
        if (text.startsWith("#")) {
            String digits = text.substring(1);
            return digits.matches("\\d{1,9}") ? byTicketNumber(Long.parseLong(digits)) : byCif(text);
        }
        Specification<Ticket> cif = byCif(CifFormat.normalize(text));
        return text.matches("\\d{1,9}") ? byTicketNumber(Long.parseLong(text)).or(cif) : cif;
    }

    private static Specification<Ticket> byTicketNumber(long number)
    {
        return (root, query, cb) -> cb.equal(root.get("ticketNumber"), number);
    }

    private static Specification<Ticket> byCif(String cif)
    {
        return (root, query, cb) -> cb.equal(cb.upper(root.get("customer").get("cif")), cif.toUpperCase());
    }

    private static TicketListRow toRow(Ticket t, SlaSnapshot snapshot)
    {
        return new TicketListRow(t.displayNumber(), t.getTitle(),
                t.getCustomer() == null ? null : t.getCustomer().getCif(),
                t.getCustomer() == null ? null : t.getCustomer().getFullName(),
                t.getStatus(), t.getPriority(), t.getOrigin(), snapshot.state(), t.getCreatedAt());
    }

    public record EvaluatedTicket(Ticket ticket, SlaSnapshot snapshot, TicketListRow row)
    {
    }
}
