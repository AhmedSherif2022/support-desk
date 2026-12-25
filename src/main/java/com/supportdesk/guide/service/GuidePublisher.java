package com.supportdesk.guide.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.common.exception.ProblemsException;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideProblemDto;
import com.supportdesk.guide.entity.Guide;
import com.supportdesk.guide.entity.GuideMatchRules;
import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.event.GuidePublishedEvent;
import com.supportdesk.guide.repository.GuideRepository;
import com.supportdesk.guide.repository.GuideVersionRepository;
import com.supportdesk.guide.validation.GuideValidator;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * E7-S6: makes a version LIVE, for the Reviewer's APPROVE_NOW and for {@link ScheduledPublishJob}. In one transaction
 * the old LIVE version is retired, the new one goes live, its match rules become the guide's, and the publish is
 * audited. Agents' screens are told after the commit (NotificationStreamService). Runs are never touched: each
 * one points at the version it started on.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuidePublisher
{
    private final GuideRepository guides;
    private final GuideVersionRepository versions;
    private final TicketCategoryRepository categories;
    private final GuideValidator validator;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * The job's way in: one SCHEDULED version whose time has come, in its own transaction. Locks the guide first, then
     * re-reads the version: a Reviewer or another run may have changed it since the job listed it.
     *
     * @return false when the version is no longer SCHEDULED and due
     */
    @Transactional
    public boolean publishDue(Long guideId, int versionNumber)
    {
        Guide guide = guides.findForUpdate(guideId).orElse(null);
        GuideVersion version = guide == null ? null
                : versions.findByGuideIdAndVersionNumber(guideId, versionNumber).orElse(null);
        if (version == null || version.getState() != GuideVersionState.SCHEDULED
                || version.getPublishAt().isAfter(clock.instant())) {
            return false;
        }
        publish(guide, version);
        return true;
    }

    /**
     * Swaps LIVE. The caller holds the guide's row lock (GuideRepository.findForUpdate) and loaded the version after
     * taking it, so a Reviewer and the job never publish the same guide at once.
     *
     * @return the number of the version it retired, or null when nothing was live
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Integer publish(Guide guide, GuideVersion version)
    {
        requireNoProblems(version);
        GuideMatchRules rules = version.effectiveMatchRules();
        TicketCategory category = categories.findByCodeIgnoreCase(rules.categoryCode())
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.CATEGORY_NOT_FOUND,
                        "There is no category with the code '" + rules.categoryCode() + "'."));

        Integer retired = versions.findByGuideIdAndState(guide.getId(), GuideVersionState.LIVE)
                .map(live -> {
                    live.retire();
                    return live.getVersionNumber();
                })
                .orElse(null);
        versions.flush();   // uk_guide_versions_one_live: the old LIVE must be RETIRED in the database first

        Instant now = clock.instant();
        version.goLive(now);
        guide.applyRules(category, rules.platforms(), rules.errorCodes());

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("retiredVersion", retired);
        // The job publishes with no user, and the version's review fields are overwritten on the next round.
        after.put("approvedBy", version.getReviewedBy() == null ? null : version.getReviewedBy().getUsername());
        after.put("note", version.getReviewNote());
        auditService.recordForCurrentUser(AuditAction.GUIDE_PUBLISHED, GuideEditorService.ENTITY,
                String.valueOf(guide.getId()), retired == null ? null : Map.of("liveVersion", retired),
                GuideEditorService.withVersion(version, after));
        events.publishEvent(new GuidePublishedEvent(guide.getId(), guide.getTitle(), version.getVersionNumber(), now));
        log.info("Guide {} v{} published{}", guide.getId(), version.getVersionNumber(),
                retired == null ? "" : "; retired v" + retired);
        return retired;
    }

    /** 422 with the list while the version's tree has any problem (a stored tree can have UNREACHABLE steps and EMPTY_OUTCOMEs). */
    void requireNoProblems(GuideVersion version)
    {
        List<GuideProblemDto> problems = GuideEditorService.toDtos(validator.validate(version.getTree()));
        if (!problems.isEmpty()) {
            throw new ProblemsException(ErrorCode.GUIDE_HAS_PROBLEMS, "Version " + version.getVersionNumber()
                    + " has " + problems.size() + " problem(s); it cannot go live.", problems);
        }
    }
}
