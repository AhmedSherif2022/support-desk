package com.supportdesk.guide.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportdesk.audit.enums.AuditAction;
import com.supportdesk.audit.service.AuditService;
import com.supportdesk.auth.entity.User;
import com.supportdesk.auth.service.CurrentUserService;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.common.exception.ProblemsException;
import com.supportdesk.guide.dto.GuideEditorDtos.CreateGuideRequest;
import com.supportdesk.guide.dto.GuideEditorDtos.EditorVersionDto;
import com.supportdesk.guide.dto.GuideEditorDtos.MatchCountDto;
import com.supportdesk.guide.dto.GuideEditorDtos.MatchRulesRequest;
import com.supportdesk.guide.dto.GuideEditorDtos.SaveVersionRequest;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideProblemDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.MatchRulesDto;
import com.supportdesk.guide.entity.Guide;
import com.supportdesk.guide.entity.GuideMatchRules;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.exception.GuideNotFoundException;
import com.supportdesk.guide.repository.GuideRepository;
import com.supportdesk.guide.repository.GuideVersionRepository;
import com.supportdesk.guide.validation.GuideProblem;
import com.supportdesk.guide.validation.GuideProblemType;
import com.supportdesk.guide.validation.GuideValidator;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import com.supportdesk.ticket.repository.TicketRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * E7-S2: the Guide Admin's editor. Agents only ever run LIVE versions, so everything here works on drafts:
 * <ul>
 *   <li>A new guide starts as version 1, a DRAFT. A new draft of a live guide is a copy of the LIVE version; the LIVE
 *       version itself never changes.</li>
 *   <li>One open version per guide (DRAFT, IN_REVIEW or SCHEDULED): a second draft is refused, so a Reviewer always
 *       compares one proposal with what is live.</li>
 *   <li>A save stores the tree and the draft's own match rules and returns the validator's problems. A tree with a
 *       missing start, an empty question or answer, a route to nowhere or a loop cannot be stored (agents' runs could
 *       not follow it), so that save is refused with the list. An unreachable step can be stored while the author is
 *       still wiring it in.</li>
 *   <li>Submit needs a reason and no problems at all.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuideEditorService
{
    static final String ENTITY = "GUIDE";

    private static final Set<GuideVersionState> OPEN = Set.of(GuideVersionState.DRAFT, GuideVersionState.IN_REVIEW,
            GuideVersionState.SCHEDULED);
    private static final List<TicketStatus> CLOSED = List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED);
    /** JPQL cannot take an empty IN list; no ticket has this error code (and PostgreSQL refuses a NUL byte). */
    private static final List<String> NO_CODES = List.of("-");

    private final GuideRepository guides;
    private final GuideVersionRepository versions;
    private final TicketCategoryRepository categories;
    private final TicketRepository tickets;
    private final GuideValidator validator;
    private final CurrentUserService currentUserService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** POST /api/admin/guides: a new guide with its first version as a DRAFT. */
    @Transactional
    public EditorVersionDto createGuide(CreateGuideRequest request)
    {
        String title = request.title().trim();
        if (guides.existsByTitleIgnoreCase(title)) {
            throw new BusinessRuleException(ErrorCode.GUIDE_TITLE_TAKEN, "A guide called '" + title + "' already exists.");
        }
        GuideMatchRules rules = rules(request.matchRules());
        TicketCategory category = category(rules.categoryCode());
        GuideTree tree = storableTree(request.tree());

        Guide guide = guides.save(Guide.create(title, blankToNull(request.description()), category,
                rules.platforms(), rules.errorCodes()));
        User author = currentUserService.getCurrentUserEntity();
        GuideVersion draft = versions.save(GuideVersion.draft(guide, 1, tree, rules, author, null));

        audit(AuditAction.GUIDE_DRAFT_CREATED, draft, Map.of("title", title));
        log.info("Guide {} '{}' created by {} as draft v1", guide.getId(), title, author.getUsername());
        return dto(draft);
    }

    /** POST /api/admin/guides/{id}/drafts: copies the LIVE version into a new DRAFT. LIVE stays as it is. */
    @Transactional
    public EditorVersionDto createDraft(Long guideId)
    {
        Guide guide = guides.findForUpdate(guideId).orElseThrow(() -> new GuideNotFoundException(guideId));
        refuseSecondOpenVersion(guideId);
        GuideVersion live = versions.findByGuideIdAndState(guideId, GuideVersionState.LIVE)
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.GUIDE_HAS_NO_LIVE_VERSION,
                        "Guide " + guideId + " has no live version to copy."));

        return copyIntoDraft(guide, live, AuditAction.GUIDE_DRAFT_CREATED);
    }

    /**
     * POST /api/admin/guides/{id}/versions/{v}/rollback (E7-S7): copies a RETIRED version into a new DRAFT, which then
     * goes through submit and review like any other change. Refused while the guide has an open version.
     */
    @Transactional
    public EditorVersionDto rollback(Long guideId, int versionNumber)
    {
        Guide guide = guides.findForUpdate(guideId).orElseThrow(() -> new GuideNotFoundException(guideId));
        GuideVersion retired = find(guideId, versionNumber);
        if (retired.getState() != GuideVersionState.RETIRED) {
            throw new BusinessRuleException(ErrorCode.GUIDE_NOT_RETIRED, "Version " + versionNumber + " is "
                    + retired.getState() + "; only a RETIRED version can be rolled back to.");
        }
        refuseSecondOpenVersion(guideId);
        return copyIntoDraft(guide, retired, AuditAction.GUIDE_ROLLED_BACK);
    }

    /** The next version number as a DRAFT with the source's tree and rules, written by the current user. */
    private EditorVersionDto copyIntoDraft(Guide guide, GuideVersion source, AuditAction action)
    {
        int number = versions.maxVersionNumber(guide.getId()) + 1;
        GuideVersion draft = versions.save(GuideVersion.draft(guide, number, source.getTree(),
                source.effectiveMatchRules(), currentUserService.getCurrentUserEntity(), source));

        audit(action, draft, Map.of("basedOnVersion", source.getVersionNumber()));
        log.info("Guide {}: draft v{} copied from {} v{}", guide.getId(), number, source.getState(),
                source.getVersionNumber());
        return dto(draft);
    }

    /** GET /api/admin/guides/{id}/versions/{v}: one version as the editor opens it. */
    @Transactional(readOnly = true)
    public EditorVersionDto version(Long guideId, int versionNumber)
    {
        return dto(find(guideId, versionNumber));
    }

    /** PUT /api/admin/guides/{id}/versions/{v}: saves a DRAFT's tree and match rules. */
    @Transactional
    public EditorVersionDto save(Long guideId, int versionNumber, SaveVersionRequest request)
    {
        GuideVersion version = find(guideId, versionNumber);
        requireDraft(version, "saved");
        GuideTree tree = storableTree(request.tree());
        GuideMatchRules rules = request.matchRules() == null ? version.effectiveMatchRules() : rules(request.matchRules());
        category(rules.categoryCode());

        version.edit(tree, rules);
        versions.flush();   // two saves at the same moment: the second fails here (DATA_CONFLICT), not after the response
        return dto(version);
    }

    /** GET /api/admin/guides/{id}/versions/{v}/match-count: open tickets this version would be shown for. */
    @Transactional(readOnly = true)
    public MatchCountDto matchCount(Long guideId, int versionNumber)
    {
        GuideMatchRules rules = find(guideId, versionNumber).effectiveMatchRules();
        List<String> codes = rules.errorCodes().isEmpty() ? NO_CODES : List.copyOf(rules.errorCodes());
        long byErrorCode = rules.errorCodes().isEmpty() ? 0
                : tickets.countOpenMatchingErrorCodes(CLOSED, rules.platforms(), codes);
        long byCategory = tickets.countOpenMatchingCategoryOnly(CLOSED, rules.platforms(), rules.categoryCode(), codes);
        return new MatchCountDto(byErrorCode + byCategory, byErrorCode, byCategory, matchRulesDto(rules));
    }

    /** POST /api/admin/guides/{id}/versions/{v}/submit: DRAFT → IN_REVIEW, with the author's reason. */
    @Transactional
    public EditorVersionDto submit(Long guideId, int versionNumber, String reason)
    {
        GuideVersion version = find(guideId, versionNumber);
        requireDraft(version, "submitted");
        List<GuideProblemDto> problems = problems(version.getTree());
        if (!problems.isEmpty()) {
            throw new ProblemsException(ErrorCode.GUIDE_HAS_PROBLEMS, "Version " + versionNumber
                    + " still has " + problems.size() + " problem(s). Fix them before submitting.", problems);
        }
        version.submit(reason.trim(), clock.instant());

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("reason", version.getChangeReason());
        after.put("basedOnVersion", version.getBasedOnVersion() == null ? null
                : version.getBasedOnVersion().getVersionNumber());
        auditService.recordForCurrentUser(AuditAction.GUIDE_SUBMITTED, ENTITY, String.valueOf(guideId),
                Map.of("version", versionNumber, "state", GuideVersionState.DRAFT.name()),
                withVersion(version, after));
        log.info("Guide {} v{} submitted for review", guideId, versionNumber);
        return dto(version);
    }

    // ---- shared with the preview ----

    GuideVersion find(Long guideId, int versionNumber)
    {
        return versions.findByGuideIdAndVersionNumber(guideId, versionNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.GUIDE_VERSION_NOT_FOUND,
                        "Guide " + guideId + " has no version " + versionNumber + "."));
    }

    // ---- tree ----

    /**
     * The editor's JSON as a GuideTree, or a 422 with every problem the validator finds. An unreachable step or an
     * outcome not written yet does not stop a save: the problem comes back in the response and blocks the submit.
     */
    private GuideTree storableTree(JsonNode json)
    {
        List<GuideProblem> blocking = validator.validate(json).stream()
                .filter(problem -> problem.type() != GuideProblemType.UNREACHABLE
                        && problem.type() != GuideProblemType.EMPTY_OUTCOME)
                .toList();
        if (!blocking.isEmpty()) {
            throw new ProblemsException(ErrorCode.GUIDE_HAS_PROBLEMS, "The guide cannot be saved with "
                    + blocking.size() + " problem(s). Fix them and save again.", toDtos(validator.validate(json)));
        }
        try {
            return objectMapper.treeToValue(json, GuideTree.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // What the validator does not check: a repeated answer key, a hint for a missing answer, an outcome
            // without its type, result or script, an unknown outcome type.
            throw new ApiException(ErrorCode.GUIDE_HAS_PROBLEMS, rootMessage(e));
        }
    }

    private List<GuideProblemDto> problems(GuideTree tree)
    {
        return toDtos(validator.validate(tree));
    }

    static List<GuideProblemDto> toDtos(List<GuideProblem> problems)
    {
        return problems.stream()
                .map(problem -> new GuideProblemDto(problem.type(), problem.stepKey(), problem.message()))
                .toList();
    }

    private static String rootMessage(Throwable e)
    {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root instanceof JsonProcessingException json ? json.getOriginalMessage() : root.getMessage();
        return message == null ? "The guide tree could not be read." : message;
    }

    // ---- rules ----

    private GuideMatchRules rules(MatchRulesRequest request)
    {
        Set<String> codes = request.errorCodes() == null ? Set.of() : request.errorCodes().stream()
                .filter(code -> code != null && !code.isBlank())
                .map(code -> code.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new));
        return new GuideMatchRules(request.categoryCode().trim().toUpperCase(Locale.ROOT), request.platforms(), codes);
    }

    private TicketCategory category(String code)
    {
        return categories.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.CATEGORY_NOT_FOUND,
                        "There is no category with the code '" + code + "'."));
    }

    private MatchRulesDto matchRulesDto(GuideMatchRules rules)
    {
        String name = categories.findByCodeIgnoreCase(rules.categoryCode()).map(TicketCategory::getName).orElse(null);
        return new MatchRulesDto(rules.categoryCode(), name, rules.platforms(), new TreeSet<>(rules.errorCodes()));
    }

    // ---- state ----

    private void refuseSecondOpenVersion(Long guideId)
    {
        if (versions.existsByGuideIdAndStateIn(guideId, OPEN)) {
            throw new BusinessRuleException(ErrorCode.GUIDE_DRAFT_ALREADY_OPEN, "Guide " + guideId
                    + " already has a version in DRAFT, IN_REVIEW or SCHEDULED. Open that one instead.");
        }
    }

    private static void requireDraft(GuideVersion version, String verb)
    {
        if (!version.isDraft()) {
            throw new BusinessRuleException(ErrorCode.GUIDE_NOT_DRAFT, "Version " + version.getVersionNumber()
                    + " is " + version.getState() + "; only a DRAFT can be " + verb + ".");
        }
    }

    private void audit(AuditAction action, GuideVersion version, Map<String, Object> extra)
    {
        auditService.recordForCurrentUser(action, ENTITY, String.valueOf(version.getGuide().getId()), null,
                withVersion(version, new LinkedHashMap<>(extra)));
    }

    static Map<String, Object> withVersion(GuideVersion version, Map<String, Object> details)
    {
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("guideId", version.getGuide().getId());
        all.put("version", version.getVersionNumber());
        all.put("state", version.getState().name());
        all.putAll(details);
        return all;
    }

    private EditorVersionDto dto(GuideVersion version)
    {
        return new EditorVersionDto(version.getGuide().getId(), version.getGuide().getTitle(),
                version.getVersionNumber(), version.getState(),
                version.getBasedOnVersion() == null ? null : version.getBasedOnVersion().getVersionNumber(),
                version.getAuthor() == null ? null : version.getAuthor().getUsername(),
                version.getChangeReason(), version.getSubmittedAt(),
                version.getReviewedBy() == null ? null : version.getReviewedBy().getUsername(), version.getReviewNote(),
                matchRulesDto(version.effectiveMatchRules()), version.getTree(), problems(version.getTree()));
    }

    private static String blankToNull(String value)
    {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
