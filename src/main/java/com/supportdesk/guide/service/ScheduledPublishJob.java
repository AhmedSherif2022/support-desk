package com.supportdesk.guide.service;

import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.repository.GuideVersionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * E7-S6: publishes SCHEDULED versions once their publish time has come (supportdesk.guides.publish-interval, default
 * one minute). Each version goes through {@link GuidePublisher} in its own transaction; one that fails (a lock
 * timeout, a database error) is logged and stays SCHEDULED for the next run, and the others still publish.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledPublishJob
{
    private final GuideVersionRepository versions;
    private final GuidePublisher publisher;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${supportdesk.guides.publish-interval:1m}",
            initialDelayString = "${supportdesk.guides.publish-interval:1m}")
    public void scheduledRun()
    {
        runOnce();
    }

    /** @return how many versions went live */
    public int runOnce()
    {
        int published = 0;
        for (GuideVersion due : versions.findByStateAndPublishAtLessThanEqualOrderByPublishAtAsc(
                GuideVersionState.SCHEDULED, clock.instant())) {
            try {
                if (publisher.publishDue(due.getGuide().getId(), due.getVersionNumber())) {
                    published++;
                }
            } catch (RuntimeException e) {
                log.error("Scheduled publish of guide {} v{} failed; it stays SCHEDULED", due.getGuide().getId(),
                        due.getVersionNumber(), e);
            }
        }
        return published;
    }
}
