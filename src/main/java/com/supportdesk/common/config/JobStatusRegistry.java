package com.supportdesk.common.config;

import com.supportdesk.common.web.CorrelationId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * E10-S2: remembers when each background job last ran and whether it ended well, for GET /health. Kept in memory, so
 * reading it never wakes the database, and each app instance reports its own jobs.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JobStatusRegistry
{
    public enum State
    {
        WAITING,                                     // has not finished a run since the app started
        OK,
        FAILED,                                      // the last run ended with an error
        LATE                                         // no run finished when one was due
    }

    /** A run may take this long before a missing one counts as LATE. */
    static final Duration GRACE = Duration.ofMinutes(4);

    public record JobStatus(String name, State state, Duration interval, Instant lastFinishedAt)
    {
    }

    private record Job(Duration interval, Instant since, Instant lastFinishedAt, boolean failed)
    {
    }

    private final Clock clock;
    private final Map<String, Job> jobs = new ConcurrentSkipListMap<>();

    /** The job as the scheduler should run it: under its own correlation ID, with its result remembered. */
    public Runnable tracked(String name, Duration interval, Runnable job)
    {
        jobs.put(name, new Job(interval, clock.instant(), null, false));
        return () -> CorrelationId.runWith(CorrelationId.create(), () -> {
            boolean failed = true;
            try {
                job.run();
                failed = false;
            } catch (RuntimeException e) {
                log.error("Background job {} failed", name, e);      // logged here, while the ID is still set
            } finally {
                boolean result = failed;
                jobs.computeIfPresent(name, (key, old) -> new Job(interval, old.since(), clock.instant(), result));
            }
        });
    }

    public List<JobStatus> all()
    {
        Instant now = clock.instant();
        return jobs.entrySet().stream()
                .map(entry -> new JobStatus(entry.getKey(), state(entry.getValue(), now), entry.getValue().interval(),
                        entry.getValue().lastFinishedAt()))
                .toList();
    }

    private static State state(Job job, Instant now)
    {
        Instant from = job.lastFinishedAt() == null ? job.since() : job.lastFinishedAt();
        if (from.plus(job.interval()).plus(GRACE).isBefore(now)) {
            return State.LATE;
        }
        if (job.lastFinishedAt() == null) {
            return State.WAITING;
        }
        return job.failed() ? State.FAILED : State.OK;
    }
}
