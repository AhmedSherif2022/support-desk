package com.supportdesk.guide.service;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;
import com.supportdesk.guide.dto.GuideChange;
import com.supportdesk.guide.dto.GuideLibraryDtos.MatchRulesDto;
import com.supportdesk.guide.dto.GuideReviewDtos.DiffHeaderDto;
import com.supportdesk.guide.dto.GuideReviewDtos.DiffView;
import com.supportdesk.guide.dto.GuideReviewDtos.GuideDiffDto;
import com.supportdesk.guide.dto.GuideReviewDtos.OutcomeRowDto;
import com.supportdesk.guide.dto.GuideReviewDtos.ReviewQueueItemDto;
import com.supportdesk.guide.dto.GuideReviewDtos.ReviewScopeDto;
import com.supportdesk.guide.dto.GuideReviewDtos.RowStatus;
import com.supportdesk.guide.dto.GuideReviewDtos.StepRowDto;
import com.supportdesk.guide.entity.GuideMatchRules;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.entity.GuideTree.Answer;
import com.supportdesk.guide.entity.GuideTree.Outcome;
import com.supportdesk.guide.entity.GuideTree.Step;
import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideChangeType;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.repository.GuideRunRepository;
import com.supportdesk.guide.repository.GuideVersionRepository;
import com.supportdesk.guide.validation.GuideProblemType;
import com.supportdesk.guide.validation.GuideValidator;
import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.repository.TicketCategoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * E7-S5: what changed between the live version of a guide and the version a Reviewer is asked to approve.
 * <ul>
 *   <li>{@link #changes(GuideTree, GuideTree)} is pure: it compares two trees and returns the typed changes in the order
 *       of the proposed guide (start step, then steps from the start, then outcomes).</li>
 *   <li>A changed outcome <b>type</b> (for example RESOLVED to ESCALATE) is flagged "check this one", with the number of
 *       runs that ended there in the last 30 days: those are the tickets that would now end differently.</li>
 *   <li>Steps the proposed version can no longer reach are marked, using Member 1's validator.</li>
 *   <li>A step that is added or removed is one change; its answers are part of it, not separate routes.</li>
 * </ul>
 * A guide never published is compared with an empty guide, so every step is STEP_ADDED.
 */
@Service
@RequiredArgsConstructor
public class GuideDiffService
{
    static final Duration RUN_WINDOW = Duration.ofDays(30);

    private final GuideVersionRepository versions;
    private final GuideRunRepository runs;
    private final TicketCategoryRepository categories;
    private final GuideValidator validator;
    private final Clock clock;

    /** GET /api/review/guides: versions waiting for a decision, oldest submit first. */
    @Transactional(readOnly = true)
    public List<ReviewQueueItemDto> queue()
    {
        return versions.findByState(GuideVersionState.IN_REVIEW).stream()
                .sorted(Comparator.comparing(GuideVersion::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(version -> version.getGuide().getTitle()))
                .map(this::queueItem)
                .toList();
    }

    /** GET /api/review/guides/{id}/versions/{v}/diff: the version against the guide's live version. */
    @Transactional(readOnly = true)
    public GuideDiffDto diff(Long guideId, int versionNumber, DiffView view)
    {
        GuideVersion proposed = versions.findByGuideIdAndVersionNumber(guideId, versionNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.GUIDE_VERSION_NOT_FOUND,
                        "Guide " + guideId + " has no version " + versionNumber + "."));
        GuideVersion live = versions.findByGuideIdAndState(guideId, GuideVersionState.LIVE).orElse(null);
        GuideTree liveTree = live == null ? null : live.getTree();

        Set<String> unreachable = unreachable(proposed.getTree());
        Instant since = clock.instant().minus(RUN_WINDOW);
        Map<String, Long> endings = runsEndingSince(guideId, since);
        List<GuideChange> changes = withRunsAndReach(changes(liveTree, proposed.getTree()), endings, unreachable);

        DiffHeaderDto header = header(proposed, live, changes, unreachable,
                runs.countRunsOfGuideSince(guideId, since));
        if (view == DiffView.WHOLE) {
            return new GuideDiffDto(header, view, changes, liveTree == null ? null : liveTree.start(),
                    proposed.getTree().start(), stepRows(liveTree, proposed.getTree(), unreachable),
                    outcomeRows(liveTree, proposed.getTree(), endings));
        }
        return new GuideDiffDto(header, view, changes, null, null, null, null);
    }

    // ---- the pure comparison ----

    /** The typed changes from {@code live} (null for a guide never published) to {@code proposed}. */
    public static List<GuideChange> changes(GuideTree live, GuideTree proposed)
    {
        Map<String, Step> liveSteps = live == null ? Map.of() : live.steps();
        Map<String, Outcome> liveOutcomes = live == null ? Map.of() : live.outcomes();
        List<GuideChange> changes = new ArrayList<>();

        if (live != null && !live.start().equals(proposed.start())) {
            changes.add(GuideChange.step(GuideChangeType.ROUTE_REMOVED, null, "step '" + live.start() + "'", null,
                    "The guide no longer starts at step '" + live.start() + "'."));
            changes.add(GuideChange.step(GuideChangeType.ROUTE_ADDED, null, null, "step '" + proposed.start() + "'",
                    "New route: the guide now starts at step '" + proposed.start() + "'."));
        }

        for (String key : stepOrder(live, proposed)) {
            Step before = liveSteps.get(key);
            Step after = proposed.steps().get(key);
            if (before == null) {
                changes.add(GuideChange.step(GuideChangeType.STEP_ADDED, key, null, after.question(),
                        "New step '" + key + "': " + after.question()));
            } else if (after == null) {
                changes.add(GuideChange.step(GuideChangeType.STEP_REMOVED, key, before.question(), null,
                        "Step '" + key + "' is removed: " + before.question()));
            } else {
                changes.addAll(stepChanges(key, before, after, liveOutcomes, proposed.outcomes()));
            }
        }

        for (String key : new TreeSet<>(proposed.outcomes().keySet())) {
            Outcome before = liveOutcomes.get(key);
            Outcome after = proposed.outcomes().get(key);
            // A removed outcome needs no line of its own: every answer that led to it shows as ROUTE_REMOVED.
            if (before == null) {
                changes.add(GuideChange.outcomeAdded(key, describe(after),
                        "New outcome '" + key + "': " + describe(after)));
            } else if (!before.equals(after)) {
                changes.add(outcomeChange(key, before, after));
            }
        }
        return changes;
    }

    private static List<GuideChange> stepChanges(String key, Step before, Step after,
                                                 Map<String, Outcome> liveOutcomes, Map<String, Outcome> outcomes)
    {
        List<GuideChange> changes = new ArrayList<>();
        if (!before.question().equals(after.question())) {
            changes.add(GuideChange.step(GuideChangeType.STEP_REWORDED, key, before.question(), after.question(),
                    "Step '" + key + "' asks: " + after.question()));
        }
        if (!Objects.equals(before.questionAr(), after.questionAr())) {
            changes.add(GuideChange.step(GuideChangeType.STEP_REWORDED, key, before.questionAr(), after.questionAr(),
                    "The Arabic question of step '" + key + "' changed."));
        }
        for (Answer was : before.answers()) {
            after.answer(was.key()).filter(now -> !now.label().equals(was.label())).ifPresent(now ->
                    changes.add(GuideChange.answer(GuideChangeType.STEP_REWORDED, key, was.key(), was.label(),
                            now.label(), "Answer '" + was.key() + "' on step '" + key + "' now reads: " + now.label())));
            after.answer(was.key()).filter(now -> !Objects.equals(now.labelAr(), was.labelAr())).ifPresent(now ->
                    changes.add(GuideChange.answer(GuideChangeType.STEP_REWORDED, key, was.key(), was.labelAr(),
                            now.labelAr(), "The Arabic text of answer '" + was.key() + "' on step '" + key
                                    + "' changed.")));
        }
        if (!Set.copyOf(before.hints()).equals(Set.copyOf(after.hints()))) {
            changes.add(GuideChange.step(GuideChangeType.STEP_REWORDED, key, hints(before), hints(after),
                    "The hints on step '" + key + "' changed."));
        }

        for (Answer was : before.answers()) {
            String wasTarget = target(was, liveOutcomes);
            Answer now = after.answer(was.key()).orElse(null);
            if (now == null) {
                changes.add(GuideChange.answer(GuideChangeType.ROUTE_REMOVED, key, was.key(), wasTarget, null,
                        "Answer '" + was.key() + "' on step '" + key + "' is removed; it led to " + wasTarget + "."));
            } else if (!Objects.equals(was.next(), now.next()) || !Objects.equals(was.outcome(), now.outcome())) {
                String nowTarget = target(now, outcomes);
                changes.add(GuideChange.answer(GuideChangeType.ROUTE_REMOVED, key, was.key(), wasTarget, null,
                        "Answer '" + was.key() + "' on step '" + key + "' no longer leads to " + wasTarget + "."));
                changes.add(GuideChange.answer(GuideChangeType.ROUTE_ADDED, key, was.key(), null, nowTarget,
                        "New route: answer '" + was.key() + "' on step '" + key + "' now leads to " + nowTarget + "."));
            }
        }
        for (Answer now : after.answers()) {
            if (before.answer(now.key()).isEmpty()) {
                String nowTarget = target(now, outcomes);
                changes.add(GuideChange.answer(GuideChangeType.ROUTE_ADDED, key, now.key(), null, nowTarget,
                        "New route: new answer '" + now.label() + "' on step '" + key + "' leads to " + nowTarget + "."));
            }
        }
        return changes;
    }

    private static GuideChange outcomeChange(String key, Outcome before, Outcome after)
    {
        List<String> parts = new ArrayList<>();
        boolean typeChanged = before.type() != after.type();
        if (typeChanged) {
            parts.add("type " + before.type() + " → " + after.type());
        }
        if (!before.result().equals(after.result())) {
            parts.add("result");
        }
        if (!before.customerScript().equals(after.customerScript())) {
            parts.add("customer script");
        }
        if (!Objects.equals(before.resultAr(), after.resultAr())) {
            parts.add("Arabic result");
        }
        if (!Objects.equals(before.customerScriptAr(), after.customerScriptAr())) {
            parts.add("Arabic customer script");
        }
        String message = "Outcome '" + key + "' changed: " + String.join(", ", parts) + "."
                + (typeChanged ? " Check this one: tickets ending here will now end as " + after.type() + "." : "");
        return GuideChange.outcome(key, describe(before), describe(after), message, typeChanged);
    }

    /**
     * Steps in reading order: from the proposed start step along the answers (breadth first), then the proposed
     * steps no route reaches, then the steps only the live version has, in its own reading order.
     */
    static List<String> stepOrder(GuideTree live, GuideTree proposed)
    {
        Set<String> order = new LinkedHashSet<>(readingOrder(proposed));
        if (live != null) {
            order.addAll(readingOrder(live));
        }
        return List.copyOf(order);
    }

    private static List<String> readingOrder(GuideTree tree)
    {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>(List.of(tree.start()));
        while (!queue.isEmpty()) {
            String key = queue.removeFirst();
            if (seen.add(key)) {
                tree.steps().get(key).answers().stream().map(Answer::next).filter(Objects::nonNull)
                        .forEach(queue::addLast);
            }
        }
        new TreeSet<>(tree.steps().keySet()).forEach(seen::add);   // unreachable steps last, by key
        return List.copyOf(seen);
    }

    private static String target(Answer answer, Map<String, Outcome> outcomes)
    {
        if (answer.next() != null) {
            return "step '" + answer.next() + "'";
        }
        Outcome outcome = outcomes.get(answer.outcome());
        return "outcome '" + answer.outcome() + "'" + (outcome == null ? "" : " (" + outcome.type() + ")");
    }

    private static String describe(Outcome outcome)
    {
        return outcome.type() + ": " + outcome.result() + " / Script: " + outcome.customerScript()
                + (outcome.resultAr() == null ? "" : " / Arabic: " + outcome.resultAr())
                + (outcome.customerScriptAr() == null ? "" : " / Arabic script: " + outcome.customerScriptAr());
    }

    private static String hints(Step step)
    {
        return step.hints().isEmpty() ? null : String.join("; ", step.hints().stream()
                .map(hint -> hint.errorCode() + " → '" + hint.answerKey() + "': " + hint.text()
                        + (hint.textAr() == null ? "" : " / " + hint.textAr()))
                .sorted().toList());
    }

    // ---- what the database adds ----

    private Set<String> unreachable(GuideTree tree)
    {
        Set<String> keys = new TreeSet<>();
        validator.validate(tree).stream()
                .filter(problem -> problem.type() == GuideProblemType.UNREACHABLE && problem.stepKey() != null)
                .forEach(problem -> keys.add(problem.stepKey()));
        return keys;
    }

    private Map<String, Long> runsEndingSince(Long guideId, Instant since)
    {
        Map<String, Long> endings = new HashMap<>();
        for (Object[] row : runs.countEndingsOfGuideSince(guideId, since)) {
            endings.put((String) row[0], ((Number) row[1]).longValue());
        }
        return endings;
    }

    private static List<GuideChange> withRunsAndReach(List<GuideChange> changes, Map<String, Long> endings,
                                                      Set<String> unreachable)
    {
        return changes.stream()
                .map(change -> change.checkThis() ? change.withRuns(endings.getOrDefault(change.outcomeKey(), 0L)) : change)
                .map(change -> change.stepKey() != null && unreachable.contains(change.stepKey())
                        ? change.markedUnreachable() : change)
                .toList();
    }

    private DiffHeaderDto header(GuideVersion proposed, GuideVersion live, List<GuideChange> changes,
                                 Set<String> unreachable, long runsLast30Days)
    {
        GuideMatchRules proposedRules = proposed.effectiveMatchRules();
        GuideMatchRules liveRules = live == null ? null : live.effectiveMatchRules();
        ReviewScopeDto scope = new ReviewScopeDto(runsLast30Days, liveRules == null ? null : rulesDto(liveRules),
                rulesDto(proposedRules), liveRules != null && !sameRules(liveRules, proposedRules));
        return new DiffHeaderDto(proposed.getGuide().getId(), proposed.getGuide().getTitle(),
                proposed.getVersionNumber(), proposed.getState(), live == null ? null : live.getVersionNumber(),
                proposed.getAuthor() == null ? null : proposed.getAuthor().getUsername(),
                proposed.getChangeReason(), proposed.getSubmittedAt(), changes.size(),
                (int) changes.stream().filter(GuideChange::checkThis).count(), List.copyOf(unreachable), scope);
    }

    private ReviewQueueItemDto queueItem(GuideVersion version)
    {
        GuideVersion live = versions.findByGuideIdAndState(version.getGuide().getId(), GuideVersionState.LIVE)
                .orElse(null);
        List<GuideChange> changes = changes(live == null ? null : live.getTree(), version.getTree());
        return new ReviewQueueItemDto(version.getGuide().getId(), version.getGuide().getTitle(),
                version.getVersionNumber(), live == null ? null : live.getVersionNumber(),
                version.getAuthor() == null ? null : version.getAuthor().getUsername(), version.getChangeReason(),
                version.getSubmittedAt(), changes.size(), (int) changes.stream().filter(GuideChange::checkThis).count());
    }

    private static List<StepRowDto> stepRows(GuideTree live, GuideTree proposed, Set<String> unreachable)
    {
        Map<String, Step> liveSteps = live == null ? Map.of() : live.steps();
        return stepOrder(live, proposed).stream().map(key -> {
            Step before = liveSteps.get(key);
            Step after = proposed.steps().get(key);
            return new StepRowDto(key, status(before, after), unreachable.contains(key), before, after);
        }).toList();
    }

    private static List<OutcomeRowDto> outcomeRows(GuideTree live, GuideTree proposed, Map<String, Long> endings)
    {
        Map<String, Outcome> liveOutcomes = live == null ? Map.of() : live.outcomes();
        Set<String> keys = new TreeSet<>(proposed.outcomes().keySet());
        keys.addAll(liveOutcomes.keySet());
        return keys.stream().map(key -> {
            Outcome before = liveOutcomes.get(key);
            Outcome after = proposed.outcomes().get(key);
            boolean checkThis = before != null && after != null && before.type() != after.type();
            return new OutcomeRowDto(key, status(before, after), checkThis,
                    checkThis ? endings.getOrDefault(key, 0L) : null, before, after);
        }).toList();
    }

    private static RowStatus status(Object before, Object after)
    {
        if (before == null) {
            return RowStatus.ADDED;
        }
        if (after == null) {
            return RowStatus.REMOVED;
        }
        return before.equals(after) ? RowStatus.UNCHANGED : RowStatus.CHANGED;
    }

    private static boolean sameRules(GuideMatchRules a, GuideMatchRules b)
    {
        return a.categoryCode().equalsIgnoreCase(b.categoryCode()) && a.platforms().equals(b.platforms())
                && a.errorCodes().equals(b.errorCodes());
    }

    private MatchRulesDto rulesDto(GuideMatchRules rules)
    {
        String name = categories.findByCodeIgnoreCase(rules.categoryCode()).map(TicketCategory::getName).orElse(null);
        return new MatchRulesDto(rules.categoryCode(), name, rules.platforms(), new TreeSet<>(rules.errorCodes()));
    }
}
