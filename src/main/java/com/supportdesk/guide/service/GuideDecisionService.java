package com.supportdesk.guide.service;

import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.guide.dto.GuideReviewDtos.DecisionRequest;
import com.supportdesk.guide.dto.GuideReviewDtos.DecisionResultDto;
import com.supportdesk.guide.entity.Guide;
import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.enums.ReviewDecision;
import com.supportdesk.guide.exception.SelfApprovalBlockedException;
import com.supportdesk.guide.repository.GuideRepository;
import com.supportdesk.guide.repository.GuideVersionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * E7-S6: a Reviewer's decision on a version IN_REVIEW: approve now (publish), approve for a set time (SCHEDULED), or
 * send back to the author as a DRAFT with a note. Nobody approves a version they wrote.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuideDecisionService
{
    private final GuideRepository guides;
    private final GuideVersionRepository versions;
    private final GuidePublisher publisher;
    private final CurrentUserService currentUserService;
    private final AuditService auditService;
    private final Clock clock;

    /**
     * POST /api/review/guides/{id}/versions/{v}/decision. Commits on a self-approval refusal so its audit row stays;
     * nothing else has changed by then.
     */
    @Transactional(noRollbackFor = SelfApprovalBlockedException.class)
    public DecisionResultDto decide(Long guideId, int versionNumber, DecisionRequest request)
    {
        ReviewDecision decision = request.decision();
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
        Instant now = clock.instant();
        if (decision == ReviewDecision.SEND_BACK && note == null) {
            throw new ApiException(ErrorCode.REVIEW_NOTE_REQUIRED, "Write what the author should change.");
        }
        if (decision == ReviewDecision.APPROVE_SCHEDULED
                && (request.publishAt() == null || !request.publishAt().isAfter(now))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "APPROVE_SCHEDULED needs a publishAt in the future.");
        }

        // Lock first, then read the version: the job or another Reviewer may be deciding on the same guide.
        Guide guide = guides.findForUpdate(guideId).orElseThrow(() -> notFound(guideId, versionNumber));
        GuideVersion version = versions.findByGuideIdAndVersionNumber(guideId, versionNumber)
                .orElseThrow(() -> notFound(guideId, versionNumber));
        GuideVersionState from = version.getState();
        // SEND_BACK also pulls back a SCHEDULED version: the only way to stop a wrong one before it goes live.
        if (from != GuideVersionState.IN_REVIEW
                && !(from == GuideVersionState.SCHEDULED && decision == ReviewDecision.SEND_BACK)) {
            throw new BusinessRuleException(ErrorCode.GUIDE_NOT_IN_REVIEW, "Version " + versionNumber + " is " + from
                    + "; only a version IN_REVIEW can be decided on, or a SCHEDULED one sent back.");
        }

        if (request.submittedAt() != null && !request.submittedAt().equals(version.getSubmittedAt())) {
            throw new BusinessRuleException(ErrorCode.DATA_CONFLICT, "Version " + versionNumber
                    + " was changed and submitted again since you opened it. Read the new changes first.");
        }

        User reviewer = currentUserService.getCurrentUserEntity();
        // Sending your own version back changes nothing agents see, so only approvals are blocked.
        if (decision != ReviewDecision.SEND_BACK && version.isAuthoredBy(reviewer)) {
            auditService.recordForCurrentUser(AuditAction.GUIDE_SELF_APPROVAL_BLOCKED, GuideEditorService.ENTITY,
                    String.valueOf(guideId), null,
                    GuideEditorService.withVersion(version, Map.of("decision", decision.name())));
            log.warn("Guide {} v{}: {} tried to approve their own version", guideId, versionNumber,
                    reviewer.getUsername());
            throw new SelfApprovalBlockedException(guideId, versionNumber);
        }

        Integer retired = null;
        switch (decision) {
            case SEND_BACK -> {
                version.sendBack(reviewer, note, now);
                audit(AuditAction.GUIDE_SENT_BACK, version, from, Map.of("note", note));
            }
            case APPROVE_SCHEDULED -> {
                publisher.requireNoProblems(version);
                version.schedule(reviewer, note, request.publishAt(), now);
                Map<String, Object> after = new LinkedHashMap<>();
                after.put("publishAt", request.publishAt().toString());
                after.put("note", note);
                audit(AuditAction.GUIDE_SCHEDULED, version, from, after);
            }
            case APPROVE_NOW -> {
                version.approve(reviewer, note, now);
                retired = publisher.publish(guide, version);
            }
        }
        log.info("Guide {} v{}: {} by {}", guideId, versionNumber, decision, reviewer.getUsername());
        return dto(version, retired);
    }

    private void audit(AuditAction action, GuideVersion version, GuideVersionState from, Map<String, Object> after)
    {
        auditService.recordForCurrentUser(action, GuideEditorService.ENTITY, String.valueOf(version.getGuide().getId()),
                Map.of("version", version.getVersionNumber(), "state", from.name()),
                GuideEditorService.withVersion(version, after));
    }

    private static ApiException notFound(Long guideId, int versionNumber)
    {
        return new ApiException(ErrorCode.GUIDE_VERSION_NOT_FOUND,
                "Guide " + guideId + " has no version " + versionNumber + ".");
    }

    private static DecisionResultDto dto(GuideVersion version, Integer retired)
    {
        return new DecisionResultDto(version.getGuide().getId(), version.getGuide().getTitle(),
                version.getVersionNumber(), version.getState(), version.getPublishAt(), version.getPublishedAt(),
                retired, version.getReviewedBy() == null ? null : version.getReviewedBy().getUsername(),
                version.getReviewNote());
    }
}
