package com.supportdesk.incident.service;
import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.health.enums.BankService;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.entity.IncidentTicket;
import com.supportdesk.incident.enums.IncidentStatus;
import com.supportdesk.incident.event.IncidentCreatedEvent;
import com.supportdesk.incident.repository.IncidentRepository;
import com.supportdesk.incident.repository.IncidentTicketRepository;
import com.supportdesk.monitor.entity.DetectedErrorEvent;
import com.supportdesk.monitor.repository.DetectedErrorEventRepository;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * E6-S3: groups mass failures into one incident so SRE sees one problem.
 * <p>
 * Two kinds of signal feed the grouping, and both count towards the same threshold:
 * <ul>
 *   <li><b>Detected errors</b>: handled errors whose automatic ticket is still open and not in an incident, grouped by
 *       error code + platform, timed by when the error occurred.</li>
 *   <li><b>Agent tickets</b>: open tickets an agent created, not in an incident, grouped by <em>category</em> +
 *       platform, timed by when the ticket was created. The group's error code is the category's default error code
 *       when it has one (so callers and detected errors of the same outage meet in one incident), otherwise the
 *       category code itself.</li>
 * </ul>
 * For each group (error code + platform) either
 * <ul>
 *   <li>join the group's OPEN incident, if there is one, with every signal, however long after its last one (an
 *       OPEN incident means the outage is still on), or</li>
 *   <li>when none is OPEN, group every burst: some window of {@code groupingWindow} with at least
 *       {@code minAffectedCustomers} <em>different</em> customers, plus the signals within one window before it and
 *       those chained within a window after it. The first burst opens the incident; a later one in the same pass
 *       joins it, since there is one OPEN incident per group.</li>
 * </ul>
 * Error candidates are the errors handled in the last two windows, plus the errors that occurred within one window
 * before the earliest of those (so a row the monitor handled late still meets its partners); agent tickets are the ones
 * created in the last two windows. Old rows are not read on every run.
 * Every linked ticket becomes CRITICAL and its errors are marked GROUPED; a new incident is audited as INCIDENT_CREATED,
 * and tickets that later join an existing one as INCIDENT_TICKETS_LINKED.
 * <p>
 * Concurrency: the whole pass holds a PostgreSQL transaction-level advisory lock, so two monitor runs (on any number
 * of instances) and an agent opening an incident by hand never group at the same time. Underneath, the partial unique
 * index on open incidents and the unique ticket_id on incident_ticket make a duplicate impossible even if the lock were
 * ever bypassed. Thresholds come from {@link IncidentSettingsService}, never from code.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IncidentGroupingService
{
    public static final String ENTITY = "INCIDENT";

    /** Arbitrary but fixed: every instance asks for the same advisory lock. */
    static final long GROUPING_LOCK_KEY = 6_003L;

    private static final List<TicketStatus> CLOSED = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final DetectedErrorEventRepository eventRepository;
    private final TicketRepository ticketRepository;
    private final IncidentRepository incidentRepository;
    private final IncidentTicketRepository incidentTicketRepository;
    private final IncidentSettingsService settings;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ApplicationEventPublisher events;


    /** @return how many tickets were linked to an incident in this pass */
    @Transactional
    public int groupRecentFailures()
    {
        // Shares the JPA transaction's connection; released automatically when the transaction ends.
        jdbc.execute("SELECT pg_advisory_xact_lock(" + GROUPING_LOCK_KEY + ")");

        int minCustomers = settings.minAffectedCustomers();
        Duration window = settings.groupingWindow();
        Instant now = clock.instant();

        // An error groups only with errors within one window of it. Two windows of handled rows cover the newest errors
        // and the look-back of an open incident. A row the monitor handled late may belong with rows that occurred near
        // it but were handled earlier, so also read every row that occurred within one window before the earliest one
        // just handled.
        Instant since = now.minus(window.multipliedBy(2));
        Instant occurredFrom = eventRepository.findEarliestOccurredHandledSince(since)
                .map(earliest -> earliest.minus(window)).orElse(since);

        Map<GroupKey, List<Signal>> groups = new LinkedHashMap<>();
        for (DetectedErrorEvent event : eventRepository.findGroupingCandidates(CLOSED, since, occurredFrom)) {
            groups.computeIfAbsent(new GroupKey(event.getErrorCode(), event.getPlatform()), k -> new ArrayList<>())
                    .add(Signal.of(event));
        }
        for (Ticket ticket : ticketRepository.findAgentTicketsForGrouping(CLOSED, since)) {
            groups.computeIfAbsent(new GroupKey(incidentCodeFor(ticket.getCategory()), ticket.getPlatform()),
                    k -> new ArrayList<>()).add(Signal.of(ticket));
        }

        int linked = 0;
        Set<Long> taken = new HashSet<>();                         // a ticket joins one incident only
        for (Map.Entry<GroupKey, List<Signal>> group : groups.entrySet()) {
            List<Signal> signals = new ArrayList<>(group.getValue());
            signals.removeIf(signal -> taken.contains(signal.ticket().getId()));
            if (signals.isEmpty()) {
                continue;
            }
            signals.sort(Comparator.comparing(Signal::at));        // stable: ties keep the query order
            linked += groupOne(group.getKey(), signals, minCustomers, window, now, taken);
        }
        return linked;
    }

    /** Agent tickets of a category group under its default error code, or under the category code when it has none. */
    static String incidentCodeFor(TicketCategory category)
    {
        String code = category.getDefaultErrorCode();
        return fit(code == null || code.isBlank() ? category.getCode() : code);
    }


    /** Category codes may be 50 characters; the incident columns hold 40. */
    private static String fit(String code)
    {
        return code.length() <= 40 ? code : code.substring(0, 40);
    }


    private int groupOne(GroupKey key, List<Signal> signals, int minCustomers, Duration window, Instant now,
                         Set<Long> taken)
    {
        Incident incident = incidentRepository.findByErrorCodeAndPlatformAndStatus(
                key.errorCode(), key.platform(), IncidentStatus.OPEN).orElse(null);
        List<Signal> remaining = new ArrayList<>(signals);
        int linked = 0;

        // While an incident is OPEN, every matching signal joins it, however long after its last one: the outage is
        // still on. The window only decides when a NEW incident opens. (Most tickets are already linked when they are
        // created, by OpenIncidentLinker; this catches the rest.)
        if (incident != null) {
            return link(incident, remaining, now, false, taken);
        }

        // No OPEN incident: every burst that reaches the threshold on its own is grouped. The first opens the
        // incident; a later burst in the same pass joins it. Fewer customers than the threshold stay separate.
        Optional<Instant> start;
        while ((start = densestWindowStart(remaining, window, minCustomers)).isPresent()) {
            // Anchored at the burst like a join: signals up to one window before its densest window belong to it too.
            List<Signal> members = chain(remaining, start.get().minus(window), start.get(), window);
            boolean created = incident == null;
            if (created) {
                Signal first = members.get(0);
                incident = incidentRepository.save(new Incident(key.errorCode(), key.platform(), first.service(),
                        first.at(), members.get(members.size() - 1).at()));
            }
            linked += link(incident, members, now, created, taken);
            remaining.removeIf(signal -> taken.contains(signal.ticket().getId()));
        }
        return linked;
    }


    /**
     * The start of the first window of {@code window} that holds at least {@code minCustomers} different customers,
     * preferring the window with the most customers. Empty when no window reaches the threshold.
     */
    private static Optional<Instant> densestWindowStart(List<Signal> sorted, Duration window, int minCustomers)
    {
        Instant bestStart = null;
        int best = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Instant start = sorted.get(i).at();
            Instant end = start.plus(window);
            Set<Long> customers = new HashSet<>();
            for (int j = i; j < sorted.size() && !sorted.get(j).at().isAfter(end); j++) {
                customers.add(sorted.get(j).customerId());
            }
            if (customers.size() > best) {
                best = customers.size();
                bestStart = start;
            }
        }
        return best >= minCustomers ? Optional.of(bestStart) : Optional.empty();
    }


    /**
     * Signals at or after {@code from}, walked in time order, while each is within {@code window} of the latest signal
     * seen so far: {@code anchor} (the open incident's latest signal) or a later one already in the chain. A signal
     * older than that latest one never moves it back. A gap longer than the window ends the chain.
     */
    private static List<Signal> chain(List<Signal> sorted, Instant from, Instant anchor, Duration window)
    {
        List<Signal> out = new ArrayList<>();
        Instant last = anchor;
        for (Signal signal : sorted) {
            Instant at = signal.at();
            if (at.isBefore(from)) {
                continue;
            }
            if (last != null && at.isAfter(last.plus(window))) {
                break;
            }
            out.add(signal);
            if (last == null || at.isAfter(last)) {
                last = at;
            }
        }
        return out;
    }


    /** Links the signals' tickets (once each), makes them CRITICAL, marks errors GROUPED and refreshes the counts. */
    private int link(Incident incident, List<Signal> signals, Instant now, boolean created, Set<Long> taken)
    {
        Map<Long, Ticket> tickets = new LinkedHashMap<>();
        int fromAgents = 0;
        for (Signal signal : signals) {
            if (tickets.putIfAbsent(signal.ticket().getId(), signal.ticket()) == null && signal.event() == null) {
                fromAgents++;
            }
            if (signal.event() != null) {
                signal.event().markGrouped();
            }
        }
        for (Ticket ticket : tickets.values()) {
            incidentTicketRepository.save(new IncidentTicket(incident, ticket, now));
            ticket.raisePriorityToCritical();
        }
        taken.addAll(tickets.keySet());

        int affected = incidentTicketRepository.countDistinctCustomers(incident.getId());
        incident.recordLinkedErrors(signals.get(0).at(), signals.get(signals.size() - 1).at(), affected);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("incidentId", incident.getId());
        after.put("errorCode", incident.getErrorCode());
        after.put("platform", incident.getPlatform().name());
        after.put("service", incident.getService());
        after.put("affectedCustomerCount", affected);
        after.put("ticketNumbers", tickets.values().stream().map(Ticket::getTicketNumber).toList());
        after.put("agentTickets", fromAgents);
        // No logged-in user in the monitor job: a null user records it as a system action. A later wave that joins
        // the incident is audited too, so the trail shows the outage came back.
        auditService.record(created ? AuditAction.INCIDENT_CREATED : AuditAction.INCIDENT_TICKETS_LINKED, null, ENTITY,
                String.valueOf(incident.getId()), null, after);
        if (created) {
            log.info("Incident {} opened for {} on {}: {} customers, {} tickets ({} from agents)", incident.getId(),
                    incident.getErrorCode(), incident.getPlatform(), affected, tickets.size(), fromAgents);
            // E9-S2: everyone hears that a known incident started. No user caused it: the monitor job found it.
            events.publishEvent(new IncidentCreatedEvent(incident.getId(), incident.getErrorCode(),
                    incident.getPlatform(), incident.getService(), incident.getTitle(), affected, null));
        }
        return tickets.size();
    }


    private record GroupKey(String errorCode, Platform platform)
    {
    }

    /**
     * One thing that points at an outage: a detected error (with its automatic ticket) or a ticket an agent created.
     * {@code event} is null for agent tickets.
     */
    private record Signal(Instant at, Long customerId, Ticket ticket, String service, DetectedErrorEvent event)
    {
        static Signal of(DetectedErrorEvent event)
        {
            return new Signal(event.getOccurredAt(), event.getCustomer().getId(), event.getTicket(), event.getService(),
                    event);
        }

        static Signal of(Ticket ticket)
        {
            // The service panel's name for the ticket's top category (AUTHENTICATION → AUTH; OTP stays OTP).
            return new Signal(ticket.getCreatedAt(), ticket.getCustomer().getId(), ticket,
                    fit(BankService.forCategory(ticket.getCategory())), null);
        }
    }
}
