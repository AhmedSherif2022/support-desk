package com.supportdesk.azure.event;

import java.time.Instant;

/**
 * E5-S6: an agent asked SRE for an update. The Team Leader is to be told; notifications come with Epic 9, which
 * listens for this event.
 */
public record SreUpdateRequestedEvent(Long ticketNumber, Long workItemId, Long requestedById, Instant requestedAt)
{
}
