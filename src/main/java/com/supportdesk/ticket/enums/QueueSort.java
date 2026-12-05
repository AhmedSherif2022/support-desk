package com.supportdesk.ticket.enums;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Comparator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

/**
 * Sort orders of the home queue (E3-S4). SLA is the default. Paused tickets are last in both.
 */
@Schema(enumAsRef = true, description = "Sort order of the home queue. Paused tickets are last in both.\n"
        + "- SLA (default): the highest SLA % used first, then the least time left, then the lower id\n"
        + "- PRIORITY: CRITICAL, HIGH, MEDIUM, then LOW; ties inside a priority follow the SLA order")
public enum QueueSort
{
    SLA,
    PRIORITY;

    public static <T> Comparator<T> riskOrder(
            Predicate<T> paused,
            ToIntFunction<T> percentUsed,
            ToLongFunction<T> remainingSeconds,
            Function<T, Long> id)
    {
        return Comparator.comparingInt((T t) -> paused.test(t) ? 1 : 0)
                .thenComparing(Comparator.comparingInt(percentUsed::applyAsInt).reversed())
                .thenComparingLong(remainingSeconds::applyAsLong)
                .thenComparing(id::apply, Comparator.nullsLast(Long::compareTo));
    }

    public static <T> Comparator<T> priorityOrder(
            Predicate<T> paused,
            Function<T, TicketPriority> priority,
            ToIntFunction<T> percentUsed,
            ToLongFunction<T> remainingSeconds,
            Function<T, Long> id)
    {
        Comparator<T> risk = riskOrder(paused, percentUsed, remainingSeconds, id);
        return Comparator.comparingInt((T t) -> paused.test(t) ? 1 : 0)
                .thenComparing(priority::apply, Comparator.nullsLast(Comparator.<TicketPriority>naturalOrder().reversed()))
                .thenComparing(risk);
    }
}
