package com.supportdesk.health.service;
import com.supportdesk.customer.enums.Platform;

import java.time.Instant;
import java.util.List;

/**
 * Read-only facts the panel classifies. Service names come as stored (a monitor service like AUTH, or a top ticket
 * category like AUTHENTICATION or OTP); the panel maps them to its rows with {@code BankService.normalize}.
 */
public interface ServiceHealthSignals
{
    record IncidentHit(Platform platform, String service, long incidentId) {}

    /** One affected customer on a service and platform: from a monitor error, or from an open agent ticket. */
    record CustomerHit(Platform platform, String service, long customerId) {}

    record NoticeHit(Platform platform, String service, long ticketNumber, boolean critical, boolean slaBreached) {}

    List<IncidentHit> openIncidentsWithOpenTickets();

    /**
     * Customers affected since {@code from}: customers with a monitor error, and customers whose open agent ticket
     * (MANUAL) was created in the window. One row per customer, service and platform per source; the panel counts
     * each customer once.
     */
    List<CustomerHit> affectedCustomersSince(Instant from);

    /** Open tickets (automatic and agent) that are CRITICAL or SLA-breached, with their service and platform. */
    List<NoticeHit> openTicketNotices();
}
