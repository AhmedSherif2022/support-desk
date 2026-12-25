package com.supportdesk.guide.service;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.AbandonedStepDto;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.ErrorCodeWithoutGuideDto;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.FixNextDto;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.GuideAnalyticsDto;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.GuideAnalyticsRowDto;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.WorstStepDto;
import com.supportdesk.guide.repository.GuideRunRepository;
import com.supportdesk.monitor.repository.DetectedErrorEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * E8-S2: the Guide Admin sees where the guides fail and fixes the right one first. Every number comes from the runs
 * themselves: the answers are replayed on the version each run is pinned to, so a run counts against the guide and the
 * step the agent actually saw, whatever has been published since.
 */
@Service
@RequiredArgsConstructor
public class GuideAnalyticsService
{
    /** The window the screen opens on, and the bounds it accepts. */
    static final int DEFAULT_DAYS = 30;
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 365;
    /** A guide is only told to be fixed once it has enough runs for its rates to mean something. */
    static final long VERDICT_MIN_RUNS = 5;
    /** A run still open this long after it started is abandoned, not in progress. */
    static final Duration ACTIVE_GRACE = Duration.ofMinutes(30);

    private final GuideRunRepository runs;
    private final DetectedErrorEventRepository errorEvents;
    private final Clock clock;

    @Transactional(readOnly = true)
    public GuideAnalyticsDto analytics(int days)
    {
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw new BusinessRuleException(ErrorCode.REQUEST_ERROR,
                    "days must be between " + MIN_DAYS + " and " + MAX_DAYS + ".");
        }
        Instant now = clock.instant();
        Instant since = now.minus(Duration.ofDays(days));
        Instant activeCutoff = now.minus(ACTIVE_GRACE);

        List<GuideStats> guides = stats(runs.analyticsByGuide(since, activeCutoff));
        Map<Long, List<StoppedStep>> stepsByGuide = stepsByGuide(runs.stoppedStepsByGuide(since, activeCutoff));

        return new GuideAnalyticsDto(days, since, now,
                verdict(guides, stepsByGuide).orElse(null),
                guides.stream().map(GuideAnalyticsService::row).toList(),
                errorCodesWithoutGuide(errorEvents.countCodesWithoutLiveGuide(since)),
                abandonedSteps(guides, stepsByGuide));
    }

    /**
     * The guide to fix next: the highest escalation rate plus abandon rate among the guides with enough runs. Ties go
     * to the guide with more runs, then to the earlier title, so the same data always names the same guide.
     */
    private static Optional<FixNextDto> verdict(List<GuideStats> guides, Map<Long, List<StoppedStep>> stepsByGuide)
    {
        return guides.stream()
                .filter(guide -> guide.runs() >= VERDICT_MIN_RUNS && guide.fixScore() > 0)   // nothing to fix, no verdict
                .sorted(Comparator.comparingDouble(GuideStats::fixScore).reversed()
                        .thenComparing(Comparator.comparingLong(GuideStats::runs).reversed())
                        .thenComparing(GuideStats::title))
                .findFirst()
                .map(guide -> new FixNextDto(guide.guideId(), guide.title(), guide.runs(), guide.escalated(),
                        guide.abandoned(), guide.escalationRate(), guide.abandonRate(),
                        worstStep(stepsByGuide.getOrDefault(guide.guideId(), List.of())).orElse(null)));
    }

    /** Where most of the guide's abandoned or escalated runs ended; ties go to the step with more abandoned runs. */
    private static Optional<WorstStepDto> worstStep(List<StoppedStep> steps)
    {
        return steps.stream()
                .filter(step -> step.ended() > 0)
                .sorted(Comparator.comparingLong(StoppedStep::ended).reversed()
                        .thenComparing(Comparator.comparingLong(StoppedStep::abandoned).reversed())
                        .thenComparing(StoppedStep::stepKey))
                .findFirst()
                .map(step -> new WorstStepDto(step.stepKey(), step.question(), step.abandoned(), step.escalated(),
                        step.ended()));
    }

    /** Every step an abandoned run stopped on, most abandoned runs first. */
    private static List<AbandonedStepDto> abandonedSteps(List<GuideStats> guides,
                                                         Map<Long, List<StoppedStep>> stepsByGuide)
    {
        Map<Long, String> titles = new LinkedHashMap<>();
        guides.forEach(guide -> titles.put(guide.guideId(), guide.title()));
        List<AbandonedStepDto> rows = new ArrayList<>();
        stepsByGuide.forEach((guideId, steps) -> steps.stream()
                .filter(step -> step.abandoned() > 0)
                .forEach(step -> rows.add(new AbandonedStepDto(guideId, titles.getOrDefault(guideId, ""),
                        step.stepKey(), step.question(), step.abandoned()))));
        rows.sort(Comparator.comparingLong(AbandonedStepDto::abandoned).reversed()
                .thenComparing(AbandonedStepDto::guideTitle)
                .thenComparing(AbandonedStepDto::stepKey));
        return rows;
    }

    private static GuideAnalyticsRowDto row(GuideStats guide)
    {
        return new GuideAnalyticsRowDto(guide.guideId(), guide.title(), guide.runs(), guide.resolved(),
                guide.resolvedShare(), guide.escalated(), guide.followUp(), guide.abandoned(),
                guide.escalationRate(), guide.abandonRate());
    }

    private static List<GuideStats> stats(List<Object[]> rows)
    {
        return rows.stream().map(row -> new GuideStats(number(row[0]), (String) row[1], number(row[2]),
                number(row[3]), number(row[4]), number(row[5]), number(row[6]))).toList();
    }

    private static Map<Long, List<StoppedStep>> stepsByGuide(List<Object[]> rows)
    {
        Map<Long, List<StoppedStep>> byGuide = new LinkedHashMap<>();
        for (Object[] row : rows) {
            byGuide.computeIfAbsent(number(row[0]), guideId -> new ArrayList<>())
                    .add(new StoppedStep((String) row[1], (String) row[2], number(row[3]), number(row[4]),
                            number(row[5])));
        }
        return byGuide;
    }

    private static List<ErrorCodeWithoutGuideDto> errorCodesWithoutGuide(List<Object[]> rows)
    {
        return rows.stream()
                .map(row -> new ErrorCodeWithoutGuideDto(((String) row[0]).toUpperCase(Locale.ROOT), number(row[1])))
                .toList();
    }

    private static long number(Object value)
    {
        return value == null ? 0L : ((Number) value).longValue();
    }

    /** A part out of a whole, 0 to 1, rounded to three places so the JSON reads the same everywhere. */
    static double rate(long part, long whole)
    {
        return whole == 0 ? 0.0 : Math.round(part * 1000.0 / whole) / 1000.0;
    }

    /** One guide's runs in the window. */
    private record GuideStats(Long guideId, String title, long runs, long resolved, long escalated, long followUp,
                              long abandoned)
    {
        double resolvedShare()
        {
            return rate(resolved, runs);
        }

        double escalationRate()
        {
            return rate(escalated, runs);
        }

        double abandonRate()
        {
            return rate(abandoned, runs);
        }

        /** The verdict's score: the share of runs that escalated plus the share that was abandoned. */
        double fixScore()
        {
            return (escalated + abandoned) / (double) runs;
        }
    }

    /** How many runs of one guide stopped on one step, and how they ended there. */
    private record StoppedStep(String stepKey, String question, long abandoned, long escalated, long ended)
    {
    }
}
