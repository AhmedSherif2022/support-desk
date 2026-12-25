package com.supportdesk.common.config;

import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.TriggerContext;

import java.time.Duration;
import java.time.Instant;

/**
 * Runs on whole multiples of the interval (15m: 10:00, 10:15, 10:30 ...), so jobs with the same interval run together
 * however long each one takes. A slow run skips the times it missed; runs of one job never overlap.
 */
public record AlignedTrigger(Duration interval) implements Trigger
{
    public AlignedTrigger
    {
        if (interval.toMillis() < 1) {
            throw new IllegalArgumentException("A job interval must be positive, got " + interval);
        }
    }

    @Override
    public Instant nextExecution(TriggerContext context)
    {
        Instant from = context.getClock().instant();
        Instant last = context.lastScheduledExecution();
        if (last != null && last.isAfter(from)) {   // the timer fired a moment early: do not pick the same time again
            from = last;
        }
        long step = interval.toMillis();
        return Instant.ofEpochMilli((Math.floorDiv(from.toEpochMilli(), step) + 1) * step);
    }
}
