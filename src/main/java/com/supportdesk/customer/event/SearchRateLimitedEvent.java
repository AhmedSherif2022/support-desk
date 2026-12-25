package com.supportdesk.customer.event;

import java.time.Duration;

/**
 * E1-S4: an agent reached the customer search limit. Published once per window, inside the search transaction, which
 * then rolls back with the 429: listen after completion, not after commit.
 */
public record SearchRateLimitedEvent(Long agentId, int maxSearches, Duration window)
{
}