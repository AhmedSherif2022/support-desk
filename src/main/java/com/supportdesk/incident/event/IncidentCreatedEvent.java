package com.supportdesk.incident.event;

import com.supportdesk.customer.enums.Platform;

/**
 * E9-S2: a known incident started — the monitor grouped a burst of failures into a new incident, or an agent opened one
 * by hand. Published inside the transaction that saves the incident, so a listener that runs after commit (E9-S2's
 * notifications) is only told once the incident is really there.
 *
 * @param title                 the agent's title for a manual incident; null for one the monitor opened
 * @param affectedCustomerCount the different customers it covers already
 * @param causedById            the agent who opened it by hand; null when the monitor job did. They are never told
 *                              about their own incident.
 */
public record IncidentCreatedEvent(Long incidentId, String errorCode, Platform platform, String service, String title,
                                   int affectedCustomerCount, Long causedById)
{
}
