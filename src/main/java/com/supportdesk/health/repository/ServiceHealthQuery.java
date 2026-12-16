package com.supportdesk.health.repository;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.health.service.ServiceHealthSignals;
import com.supportdesk.incident.enums.IncidentStatus;
import com.supportdesk.ticket.enums.SlaState;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Repository
@RequiredArgsConstructor
public class ServiceHealthQuery implements ServiceHealthSignals
{
    private static final List<TicketStatus> CLOSED = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);

    private final EntityManager em;


    @Override
    public List<IncidentHit> openIncidentsWithOpenTickets()
    {
        List<Object[]> rows = em.createQuery("""
                select i.platform, i.service, i.id
                from Incident i
                where i.status = :open
                  and exists (
                    select 1 from IncidentTicket link
                    where link.incident = i and link.ticket.status not in :closed)
                """, Object[].class)
                .setParameter("open", IncidentStatus.OPEN)
                .setParameter("closed", CLOSED)
                .getResultList();
        return rows.stream()
                .map(row -> new IncidentHit((Platform) row[0], upper(row[1]), (Long) row[2]))
                .toList();
    }

    @Override
    public List<CustomerHit> affectedCustomersSince(Instant from)
    {
        // Monitor errors: the error's own service (AUTH, PAYMENTS ...).
        List<Object[]> errors = em.createQuery("""
                select distinct e.platform, upper(e.service), e.customer.id
                from DetectedErrorEvent e
                where e.occurredAt >= :from
                """, Object[].class)
                .setParameter("from", from)
                .getResultList();
        // Agent tickets: still open, created in the window; the service is the top category (mapped by the panel).
        List<Object[]> tickets = em.createQuery("""
                select distinct t.platform, coalesce(p.code, c.code), t.customer.id
                from Ticket t
                join t.category c
                left join c.parent p
                where t.origin = :manual
                  and t.platform is not null
                  and t.status not in :closed
                  and t.createdAt >= :from
                """, Object[].class)
                .setParameter("manual", TicketOrigin.MANUAL)
                .setParameter("closed", CLOSED)
                .setParameter("from", from)
                .getResultList();
        return java.util.stream.Stream.concat(errors.stream(), tickets.stream())
                .map(row -> new CustomerHit((Platform) row[0], upper(row[1]), ((Number) row[2]).longValue()))
                .toList();
    }

    @Override
    public List<NoticeHit> openTicketNotices()
    {
        // Automatic tickets: the service of the error that opened them.
        List<Object[]> auto = em.createQuery("""
                select e.platform, upper(e.service), t.ticketNumber, t.priority, t.slaState
                from DetectedErrorEvent e
                join e.ticket t
                where t.origin = :origin
                  and t.triage = false
                  and t.status not in :closed
                  and (t.priority = :critical or t.slaState = :breached)
                """, Object[].class)
                .setParameter("origin", TicketOrigin.AUTO_CREATED)
                .setParameter("closed", CLOSED)
                .setParameter("critical", TicketPriority.CRITICAL)
                .setParameter("breached", SlaState.BREACHED)
                .getResultList();
        // Agent tickets: their top category.
        List<Object[]> manual = em.createQuery("""
                select t.platform, coalesce(p.code, c.code), t.ticketNumber, t.priority, t.slaState
                from Ticket t
                join t.category c
                left join c.parent p
                where t.origin = :manual
                  and t.platform is not null
                  and t.status not in :closed
                  and (t.priority = :critical or t.slaState = :breached)
                """, Object[].class)
                .setParameter("manual", TicketOrigin.MANUAL)
                .setParameter("closed", CLOSED)
                .setParameter("critical", TicketPriority.CRITICAL)
                .setParameter("breached", SlaState.BREACHED)
                .getResultList();
        return java.util.stream.Stream.concat(auto.stream(), manual.stream())
                .map(row -> new NoticeHit((Platform) row[0], upper(row[1]), (Long) row[2],
                        row[3] == TicketPriority.CRITICAL, row[4] == SlaState.BREACHED))
                .toList();
    }

    private static String upper(Object service)
    {
        return service == null ? "" : service.toString().toUpperCase(Locale.ROOT);
    }
}
