package com.supportdesk.guide.service;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideLibraryDetailDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideLibraryItemDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideProblemDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideVersionRowDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideVersionViewDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.MatchRulesDto;
import com.supportdesk.guide.entity.Guide;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.exception.GuideNotFoundException;
import com.supportdesk.guide.repository.GuideRepository;
import com.supportdesk.guide.repository.GuideRunRepository;
import com.supportdesk.guide.repository.GuideVersionRepository;
import com.supportdesk.guide.validation.GuideValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * E7-S1: the guide library a Guide Admin authors from and a Reviewer reads. Read-only: it never changes a guide.
 * The problems it returns are Member 1's validator (S3) applied to the stored trees.
 */
@Service
@RequiredArgsConstructor
public class GuideLibraryService
{
    /** A version a Guide Admin can still change, or a Reviewer still has to decide on. */
    private static final Set<GuideVersionState> OPEN = Set.of(GuideVersionState.DRAFT, GuideVersionState.IN_REVIEW,
            GuideVersionState.SCHEDULED);

    private final GuideRepository guides;
    private final GuideVersionRepository versions;
    private final GuideRunRepository runs;
    private final GuideValidator validator;

    /** Every guide with its live version, the one open version, its match rules and how its runs ended. */
    @Transactional(readOnly = true)
    public List<GuideLibraryItemDto> library()
    {
        Map<Long, RunStats> stats = runStats();
        Map<Long, List<GuideVersion>> byGuide = new HashMap<>();
        // A few dozen rows, grouped by guide below; newest first, like guide(id), so both show the same open version.
        for (GuideVersion version : versions.findAll(Sort.by(Sort.Direction.DESC, "versionNumber"))) {
            byGuide.computeIfAbsent(version.getGuide().getId(), guideId -> new ArrayList<>()).add(version);
        }
        return guides.findAll(Sort.by("title")).stream()
                .map(guide -> item(guide, byGuide.getOrDefault(guide.getId(), List.of()),
                        stats.getOrDefault(guide.getId(), RunStats.NONE)))
                .toList();
    }

    /** One guide with both versions' trees, so a Reviewer can read it without opening the editor. */
    @Transactional(readOnly = true)
    public GuideLibraryDetailDto guide(Long guideId)
    {
        Guide guide = guides.findById(guideId).orElseThrow(() -> new GuideNotFoundException(guideId));
        List<GuideVersion> found = versions.findByGuideIdOrderByVersionNumberDesc(guideId);
        GuideVersion live = live(found);
        GuideVersion open = open(found);
        RunStats stats = runStats().getOrDefault(guideId, RunStats.NONE);
        return new GuideLibraryDetailDto(guide.getId(), guide.getTitle(), description(guide), matchRules(guide),
                stats.runs(), stats.completedRuns(), stats.resolveRatePercent(),
                live == null ? null : view(live), open == null ? null : view(open),
                found.stream().map(version -> new GuideVersionRowDto(version.getVersionNumber(), version.getState(),
                        version.getPublishedAt())).toList());
    }

    /** GET /api/admin/guides/{id}/versions/{v}/problems: what is wrong with one stored version. */
    @Transactional(readOnly = true)
    public List<GuideProblemDto> problems(Long guideId, int versionNumber)
    {
        GuideVersion version = versions.findByGuideIdAndVersionNumber(guideId, versionNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.GUIDE_VERSION_NOT_FOUND,
                        "Guide " + guideId + " has no version " + versionNumber + "."));
        return problems(version.getTree());
    }

    private GuideLibraryItemDto item(Guide guide, List<GuideVersion> found, RunStats stats)
    {
        GuideVersion live = live(found);
        GuideVersion open = open(found);
        return new GuideLibraryItemDto(guide.getId(), guide.getTitle(), description(guide), matchRules(guide),
                live == null ? null : live.getVersionNumber(),
                open == null ? null : open.getVersionNumber(),
                open == null ? null : open.getState(),
                stats.runs(), stats.completedRuns(), stats.resolveRatePercent());
    }

    private GuideVersionViewDto view(GuideVersion version)
    {
        return new GuideVersionViewDto(version.getId(), version.getVersionNumber(), version.getState(),
                version.getPublishedAt(), version.getTree(), problems(version.getTree()));
    }

    private List<GuideProblemDto> problems(GuideTree tree)
    {
        return validator.validate(tree).stream()
                .map(problem -> new GuideProblemDto(problem.type(), problem.stepKey(), problem.message()))
                .toList();
    }

    private static MatchRulesDto matchRules(Guide guide)
    {
        // Plain copies, not Hibernate's lazy sets: Jackson serializes the DTO after the transaction has closed.
        return new MatchRulesDto(guide.getCategory().getCode(), guide.getCategory().getName(),
                Set.copyOf(guide.getPlatforms()), Set.copyOf(guide.getErrorCodes()));
    }

    private static String description(Guide guide)
    {
        return guide.getDescription();
    }

    private static GuideVersion live(List<GuideVersion> found)
    {
        return found.stream().filter(version -> version.getState() == GuideVersionState.LIVE).findFirst().orElse(null);
    }

    private static GuideVersion open(List<GuideVersion> found)
    {
        return found.stream().filter(version -> OPEN.contains(version.getState())).findFirst().orElse(null);
    }

    private Map<Long, RunStats> runStats()
    {
        Map<Long, RunStats> stats = new HashMap<>();
        for (Object[] row : runs.runStatsByGuide()) {
            stats.put(((Number) row[0]).longValue(), new RunStats(((Number) row[1]).longValue(),
                    ((Number) row[2]).longValue(), ((Number) row[3]).longValue()));
        }
        return stats;
    }

    /** How a guide's runs ended. The resolve rate counts only the runs that finished with an outcome applied. */
    private record RunStats(long runs, long completedRuns, long resolvedRuns)
    {
        private static final RunStats NONE = new RunStats(0, 0, 0);

        Integer resolveRatePercent()
        {
            return completedRuns == 0 ? null : (int) Math.round(resolvedRuns * 100.0 / completedRuns);
        }
    }
}
