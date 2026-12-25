package com.supportdesk.common.config;

import com.supportdesk.common.config.JobStatusRegistry.State;
import com.supportdesk.common.web.CorrelationId;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** E10-S2: what GET /health says about a job. */
class JobStatusRegistryTest
{
    private static final Instant START = Instant.parse("2027-01-01T10:00:00Z");
    private static final Duration QUARTER = Duration.ofMinutes(15);

    private final Clock clock = mock();
    private final JobStatusRegistry registry = new JobStatusRegistry(clock);

    @Test
    void waitsThenOkThenLateWhenNoRunFinishesInTime()
    {
        at(0);
        Runnable job = registry.tracked("monitor", QUARTER, () -> { });
        assertThat(state()).isEqualTo(State.WAITING);

        at(15);
        job.run();
        assertThat(state()).isEqualTo(State.OK);
        at(33);
        assertThat(state()).isEqualTo(State.OK);          // due at 30, still inside the 4 minutes' grace
        at(35);
        assertThat(state()).isEqualTo(State.LATE);
    }

    @Test
    void aJobThatNeverRanBecomesLateToo()
    {
        at(0);
        registry.tracked("monitor", QUARTER, () -> { });
        at(20);
        assertThat(state()).isEqualTo(State.LATE);
    }

    @Test
    void aFailureIsRememberedUntilTheNextGoodRun()
    {
        at(0);
        boolean[] broken = {true};
        Runnable job = registry.tracked("monitor", QUARTER, () -> {
            if (broken[0]) {
                throw new IllegalStateException("boom");
            }
        });
        job.run();
        assertThat(state()).isEqualTo(State.FAILED);
        broken[0] = false;
        job.run();
        assertThat(state()).isEqualTo(State.OK);
    }

    @Test
    void eachRunHasItsOwnCorrelationId()
    {
        at(0);
        List<String> ids = new ArrayList<>();
        Runnable job = registry.tracked("monitor", QUARTER, () -> ids.add(CorrelationId.current()));
        job.run();
        job.run();
        assertThat(ids).doesNotContainNull().doesNotHaveDuplicates().hasSize(2);
        assertThat(CorrelationId.current()).isNull();
    }

    private void at(int minutes)
    {
        when(clock.instant()).thenReturn(START.plus(Duration.ofMinutes(minutes)));
    }

    private State state()
    {
        return registry.all().getFirst().state();
    }
}
