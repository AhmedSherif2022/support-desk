package com.supportdesk.guide.service;

import com.supportdesk.guide.dto.GuideChange;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.entity.GuideTree.Answer;
import com.supportdesk.guide.entity.GuideTree.Hint;
import com.supportdesk.guide.entity.GuideTree.Outcome;
import com.supportdesk.guide.entity.GuideTree.Step;
import com.supportdesk.guide.enums.OutcomeType;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.supportdesk.guide.enums.GuideChangeType.OUTCOME_ADDED;
import static com.supportdesk.guide.enums.GuideChangeType.OUTCOME_CHANGED;
import static com.supportdesk.guide.enums.GuideChangeType.ROUTE_ADDED;
import static com.supportdesk.guide.enums.GuideChangeType.ROUTE_REMOVED;
import static com.supportdesk.guide.enums.GuideChangeType.STEP_ADDED;
import static com.supportdesk.guide.enums.GuideChangeType.STEP_REMOVED;
import static com.supportdesk.guide.enums.GuideChangeType.STEP_REWORDED;
import static org.assertj.core.api.Assertions.assertThat;

/** E7-S5: the pure comparison, one case per change type. No database. */
class GuideDiffServiceTest
{
    // live: q1 → (yes) q2 → fixed / escalate; q1 → (no) update
    private static final Outcome UPDATE = new Outcome(OutcomeType.FOLLOW_UP, "Asked to update", "Please update.");
    private static final Outcome FIXED = new Outcome(OutcomeType.RESOLVED, "Restart fixed it", "Glad it works.");
    private static final Outcome ESCALATE = new Outcome(OutcomeType.ESCALATE, "Still failing", "Passing it on.");

    @Test
    void theSameTreeHasNoChanges()
    {
        assertThat(GuideDiffService.changes(live(), live())).isEmpty();
    }

    @Test
    void aNewStepIsOneChange_andTheRerouteToItIsRemovedPlusAdded()
    {
        Map<String, Step> steps = new HashMap<>(live().steps());
        steps.put("q2", new Step("Did restarting the app help?", List.of(
                new Answer("yes", "Yes", null, "fixed"), new Answer("no", "No", "q3", null)), List.of()));
        steps.put("q3", new Step("Is the phone rooted?", List.of(new Answer("ok", "OK", null, "escalate")), List.of()));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", steps, live().outcomes()));

        assertThat(changes).extracting(GuideChange::type).containsExactly(ROUTE_REMOVED, ROUTE_ADDED, STEP_ADDED);
        assertThat(changes.get(0).before()).isEqualTo("outcome 'escalate' (ESCALATE)");
        assertThat(changes.get(1).after()).isEqualTo("step 'q3'");
        assertThat(changes.get(1).answerKey()).isEqualTo("no");
        assertThat(changes.get(2).stepKey()).isEqualTo("q3");
        assertThat(changes.get(2).after()).isEqualTo("Is the phone rooted?");
    }

    @Test
    void aDroppedStepIsOneChange()
    {
        Map<String, Step> steps = new HashMap<>(live().steps());
        steps.remove("q2");
        steps.put("q1", new Step("Is the app on the latest version?", List.of(
                new Answer("yes", "Yes", null, "fixed"), new Answer("no", "No", null, "update")), List.of(hint())));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", steps, live().outcomes()));

        assertThat(changes).extracting(GuideChange::type).containsExactly(ROUTE_REMOVED, ROUTE_ADDED, STEP_REMOVED);
        assertThat(changes.get(2).stepKey()).isEqualTo("q2");
        assertThat(changes.get(2).before()).isEqualTo("Did restarting the app help?");
    }

    /** E10-S4: a Reviewer must see a change that touches only the Arabic. */
    @Test
    void arabicOnlyEditsAreShownToTheReviewer()
    {
        Step q1 = live().steps().get("q1");
        Answer yes = q1.answer("yes").orElseThrow();
        Map<String, Step> steps = new HashMap<>(live().steps());
        steps.put("q1", new Step(q1.question(), List.of(
                new Answer(yes.key(), yes.label(), yes.next(), yes.outcome(), "نعم"), q1.answer("no").orElseThrow()),
                List.of(new Hint("ERR_AUTH_503", "no", hint().text(), "إصدار قديم")), "هل التطبيق محدث؟"));
        Map<String, Outcome> outcomes = new HashMap<>(live().outcomes());
        outcomes.put("fixed", new Outcome(FIXED.type(), FIXED.result(), FIXED.customerScript(), "تم", "سعداء بذلك"));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", steps, outcomes));

        assertThat(changes).hasSize(4);
        assertThat(changes.get(0).after()).isEqualTo("هل التطبيق محدث؟");
        assertThat(changes.get(1).after()).isEqualTo("نعم");
        assertThat(changes.get(2).after()).contains("إصدار قديم");
        assertThat(changes.get(3).message()).contains("Arabic result, Arabic customer script");
        assertThat(changes.get(3).after()).contains("سعداء بذلك");
    }

    @Test
    void aNewQuestionTextALabelAndHintsAreRewordings()
    {
        Map<String, Step> steps = new HashMap<>(live().steps());
        steps.put("q1", new Step("Which app version is installed?", List.of(
                new Answer("yes", "The latest", "q2", null), new Answer("no", "No", null, "update")), List.of()));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", steps, live().outcomes()));

        assertThat(changes).extracting(GuideChange::type).containsOnly(STEP_REWORDED).hasSize(3);
        assertThat(changes.get(0).after()).isEqualTo("Which app version is installed?");
        assertThat(changes.get(1).answerKey()).isEqualTo("yes");
        assertThat(changes.get(1).before()).isEqualTo("Yes");
        assertThat(changes.get(1).after()).isEqualTo("The latest");
        assertThat(changes.get(2).message()).contains("hints");
        assertThat(changes.get(2).after()).isNull();
    }

    @Test
    void aNewAnswerIsANewRoute_andADroppedAnswerARemovedOne()
    {
        Map<String, Step> steps = new HashMap<>(live().steps());
        steps.put("q2", new Step("Did restarting the app help?", List.of(
                new Answer("yes", "Yes", null, "fixed"), new Answer("later", "Will try later", null, "update")),
                List.of()));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", steps, live().outcomes()));

        assertThat(changes).extracting(GuideChange::type).containsExactly(ROUTE_REMOVED, ROUTE_ADDED);
        assertThat(changes.get(0).answerKey()).isEqualTo("no");
        assertThat(changes.get(1).answerKey()).isEqualTo("later");
        assertThat(changes.get(1).message()).startsWith("New route: new answer 'Will try later'");
    }

    @Test
    void aNewOutcomeIsListedWithItsCustomerScript()
    {
        Map<String, Outcome> outcomes = new HashMap<>(live().outcomes());
        outcomes.put("wifi", new Outcome(OutcomeType.FOLLOW_UP, "Asked to try Wi-Fi", "Please try on Wi-Fi."));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", live().steps(), outcomes));

        assertThat(changes).extracting(GuideChange::type).containsExactly(OUTCOME_ADDED);
        assertThat(changes.get(0).outcomeKey()).isEqualTo("wifi");
        assertThat(changes.get(0).after()).contains("Please try on Wi-Fi.");
        assertThat(changes.get(0).checkThis()).isFalse();
    }

    @Test
    void anOutcomeWhoseTypeChangesIsFlaggedCheckThis_butNewWordsAreNot()
    {
        Map<String, Outcome> outcomes = new HashMap<>(live().outcomes());
        outcomes.put("fixed", new Outcome(OutcomeType.ESCALATE, "Restart fixed it", "Glad it works."));
        outcomes.put("update", new Outcome(OutcomeType.FOLLOW_UP, "Asked to update", "Please update the app today."));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q1", live().steps(), outcomes));

        assertThat(changes).extracting(GuideChange::type).containsExactly(OUTCOME_CHANGED, OUTCOME_CHANGED);
        GuideChange fixed = changes.get(0);
        assertThat(fixed.outcomeKey()).isEqualTo("fixed");
        assertThat(fixed.checkThis()).isTrue();
        assertThat(fixed.message()).contains("RESOLVED → ESCALATE").contains("Check this one");
        GuideChange update = changes.get(1);
        assertThat(update.outcomeKey()).isEqualTo("update");
        assertThat(update.checkThis()).isFalse();
        assertThat(update.message()).contains("customer script").doesNotContain("type");
    }

    @Test
    void aNewStartStepIsARouteChangeWithNoStep()
    {
        Map<String, Step> steps = new HashMap<>(live().steps());
        steps.put("q0", new Step("Is the phone online?", List.of(new Answer("yes", "Yes", "q1", null)), List.of()));

        List<GuideChange> changes = GuideDiffService.changes(live(), tree("q0", steps, live().outcomes()));

        assertThat(changes).extracting(GuideChange::type).containsExactly(ROUTE_REMOVED, ROUTE_ADDED, STEP_ADDED);
        assertThat(changes.get(0).stepKey()).isNull();
        assertThat(changes.get(0).before()).isEqualTo("step 'q1'");
        assertThat(changes.get(1).after()).isEqualTo("step 'q0'");
    }

    @Test
    void aGuideNeverPublishedIsAllNewStepsThenAllNewOutcomes_inReadingOrder()
    {
        List<GuideChange> changes = GuideDiffService.changes(null, live());

        assertThat(changes).extracting(GuideChange::type)
                .containsExactly(STEP_ADDED, STEP_ADDED, OUTCOME_ADDED, OUTCOME_ADDED, OUTCOME_ADDED);
        assertThat(changes.subList(0, 2)).extracting(GuideChange::stepKey).containsExactly("q1", "q2");
    }

    @Test
    void stepsAreListedFromTheStartStep_thenUnreachableOnes_thenRemovedOnes()
    {
        Map<String, Step> steps = new HashMap<>();
        steps.put("z-start", new Step("First?", List.of(new Answer("a", "A", "m-middle", null)), List.of()));
        steps.put("m-middle", new Step("Second?", List.of(new Answer("a", "A", null, "fixed")), List.of()));
        steps.put("a-loose", new Step("Loose?", List.of(new Answer("a", "A", null, "fixed")), List.of()));
        GuideTree proposed = tree("z-start", steps, live().outcomes());

        assertThat(GuideDiffService.stepOrder(live(), proposed))
                .containsExactly("z-start", "m-middle", "a-loose", "q1", "q2");
    }

    // ---- trees ----

    private static GuideTree live()
    {
        Map<String, Step> steps = new HashMap<>();
        steps.put("q1", new Step("Is the app on the latest version?", List.of(
                new Answer("yes", "Yes", "q2", null), new Answer("no", "No", null, "update")), List.of(hint())));
        steps.put("q2", new Step("Did restarting the app help?", List.of(
                new Answer("yes", "Yes", null, "fixed"), new Answer("no", "No", null, "escalate")), List.of()));
        return tree("q1", steps, Map.of("update", UPDATE, "fixed", FIXED, "escalate", ESCALATE));
    }

    private static Hint hint()
    {
        return new Hint("ERR_AUTH_503", "no", "Old app versions get ERR_AUTH_503.");
    }

    private static GuideTree tree(String start, Map<String, Step> steps, Map<String, Outcome> outcomes)
    {
        return new GuideTree(start, steps, outcomes);
    }
}
