package com.supportdesk.customer.service;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.supportdesk.customer.event.SearchRateLimitedEvent;
import org.springframework.context.ApplicationEventPublisher;

/**
 * E1-S4: more than 30 customer searches by one agent in 10 minutes are refused with 429.
 * shortcut: counts live in this app instance's memory; move them to a shared store (Redis, DB) before running
 * more than one instance, or each instance allows 30.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SearchRateLimiter
{
    static final int MAX_SEARCHES = 30;
    static final Duration WINDOW = Duration.ofMinutes(10);

    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final Map<Long, Deque<Instant>> recentSearches = new ConcurrentHashMap<>();
    /** When each agent's leader was last told, so repeated refusals do not flood them. */
    private final Map<Long, Instant> lastReported = new ConcurrentHashMap<>();

    public void check(Long agentId)
    {
        Instant now = clock.instant();
        Deque<Instant> searches = recentSearches.computeIfAbsent(agentId, id -> new ArrayDeque<>());
        synchronized (searches) {
            while (!searches.isEmpty() && !searches.peekFirst().isAfter(now.minus(WINDOW))) {
                searches.pollFirst();
            }
            if (searches.size() >= MAX_SEARCHES) {
                log.warn("Search rate limit hit: agentId={}, searches in last {} = {}", agentId, WINDOW, searches.size());
                Instant told = lastReported.get(agentId);
                if (told == null || !told.isAfter(now.minus(WINDOW))) {
                    lastReported.put(agentId, now);
                    events.publishEvent(new SearchRateLimitedEvent(agentId, MAX_SEARCHES, WINDOW));
                }
                throw new ApiException(ErrorCode.TOO_MANY_SEARCHES);
            }
            searches.addLast(now);
        }
    }
}
