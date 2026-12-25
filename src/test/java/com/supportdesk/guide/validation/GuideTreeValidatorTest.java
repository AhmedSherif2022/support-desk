package com.supportdesk.guide.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportdesk.guide.entity.GuideTree;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E7-S3: one test per problem type, on the JSON the editor sends. No Spring, no database.
 * A guide tree that breaks the tree's own rules can only be caught here: GuideTree's constructor throws on it.
 */
class GuideTreeValidatorTest
{
    private static final ObjectMapper JSON = new ObjectMapper();
    private final GuideTreeValidator validator = new GuideTreeValidator(JSON);

    private static final String VALID = """
            {"start": "app-version",
             "steps": {
               "app-version":  {"question": "On 5.2 or later?",
                                "answers": [{"key": "yes", "label": "Yes", "next": "other-device"},
                                            {"key": "no",  "label": "No",  "outcome": "update"}]},
               "other-device": {"question": "Works on another device?",
                                "answers": [{"key": "yes", "label": "Yes", "outcome": "update"},
                                            {"key": "no",  "label": "No",  "outcome": "escalate"}]}},
             "outcomes": {
               "update":   {"type": "RESOLVED", "result": "Updated", "customerScript": "Update the app."},
               "escalate": {"type": "ESCALATE", "result": "Escalated", "customerScript": "Engineers are on it."}}}
            """;

    private List<GuideProblem> validate(String json) throws Exception
    {
        JsonNode tree = JSON.readTree(json);
        return validator.validate(tree);
    }

    @Test
    void validTree_hasNoProblems() throws Exception
    {
        assertThat(validate(VALID)).isEmpty();
    }

    /** These pass the preview but break every real run: the run cannot store them. */
    @Test
    void whatARunCannotStoreIsAProblem() throws Exception
    {
        String longKey = "k".repeat(61);
        assertThat(validate(VALID.replace("other-device", longKey))).extracting(GuideProblem::type)
                .containsExactly(GuideProblemType.TOO_LONG);
        assertThat(validate(VALID.replace("\"escalate\"", "\"" + longKey + "\""))).extracting(GuideProblem::type)
                .containsExactly(GuideProblemType.TOO_LONG);
        assertThat(validate(VALID.replace("Update the app.", "s".repeat(1985)))).isEmpty();
        assertThat(validate(VALID.replace("Update the app.", "s".repeat(1986)))).extracting(GuideProblem::type)
                .containsExactly(GuideProblemType.TOO_LONG);
        assertThat(validate(VALID.replace("\"customerScript\": \"Update the app.\"",
                "\"customerScript\": \"Update the app.\", \"customerScriptAr\": \"" + "س".repeat(1986) + "\"")))
                .extracting(GuideProblem::type).containsExactly(GuideProblemType.TOO_LONG);
        assertThat(validate(VALID.replace("Update the app.", " "))).extracting(GuideProblem::type)
                .containsExactly(GuideProblemType.EMPTY_OUTCOME);
    }

    @Test
    void missingStart_whenTheTreeHasNoStartStep() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"steps": {"only": {"question": "Any question?", "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.MISSING_START);
            assertThat(problem.stepKey()).isNull();
            assertThat(problem.message()).isEqualTo("The guide has no start step.");
        });
    }

    @Test
    void missingStart_whenTheStartStepDoesNotExist() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"other": {"question": "Any question?", "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.MISSING_START);
            assertThat(problem.message()).isEqualTo("The start step 'app-version' does not exist.");
        });
    }

    @Test
    void emptyQuestion_whenAStepHasNoQuestionText() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"app-version": {"question": "  ",
                                           "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.EMPTY_QUESTION);
            assertThat(problem.stepKey()).isEqualTo("app-version");
        });
    }

    @Test
    void emptyAnswer_whenAStepHasNoAnswers() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"app-version": {"question": "On 5.2 or later?", "answers": []}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.EMPTY_ANSWER);
            assertThat(problem.stepKey()).isEqualTo("app-version");
            assertThat(problem.message()).isEqualTo("Step 'app-version' has no answers.");
        });
    }

    @Test
    void emptyAnswer_whenAnAnswerHasNoLabel() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"app-version": {"question": "On 5.2 or later?",
                                           "answers": [{"key": "yes", "label": "", "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.EMPTY_ANSWER);
            assertThat(problem.stepKey()).isEqualTo("app-version");
            assertThat(problem.message()).isEqualTo("Step 'app-version' has an answer without a key or a label.");
        });
    }

    @Test
    void missingTarget_whenAnAnswerLeadsToAStepThatDoesNotExist() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"app-version": {"question": "On 5.2 or later?",
                                           "answers": [{"key": "yes", "label": "Yes", "next": "other-device"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.MISSING_TARGET);
            assertThat(problem.stepKey()).isEqualTo("app-version");
            assertThat(problem.message())
                    .isEqualTo("Answer 'yes' on step 'app-version' leads to step 'other-device', which does not exist.");
        });
    }

    @Test
    void missingTarget_whenAnAnswerLeadsToAnOutcomeThatDoesNotExist() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"app-version": {"question": "On 5.2 or later?",
                                           "answers": [{"key": "yes", "label": "Yes", "outcome": "update"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.MISSING_TARGET);
            assertThat(problem.message())
                    .isEqualTo("Answer 'yes' on step 'app-version' leads to outcome 'update', which does not exist.");
        });
    }

    @Test
    void missingTarget_whenAnAnswerLeadsNowhere() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {"app-version": {"question": "On 5.2 or later?",
                                           "answers": [{"key": "yes", "label": "Yes"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.MISSING_TARGET);
            assertThat(problem.message()).isEqualTo(
                    "Answer 'yes' on step 'app-version' leads nowhere: it needs a next step or an outcome.");
        });
    }

    @Test
    void loop_whenTheAnswersComeBackToAnEarlierStep() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {
                   "app-version":  {"question": "On 5.2 or later?",
                                    "answers": [{"key": "yes", "label": "Yes", "next": "other-device"},
                                                {"key": "no",  "label": "No",  "outcome": "done"}]},
                   "other-device": {"question": "Works on another device?",
                                    "answers": [{"key": "yes", "label": "Yes", "next": "app-version"},
                                                {"key": "no",  "label": "No",  "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.LOOP);
            assertThat(problem.stepKey()).isEqualTo("app-version");
            assertThat(problem.message()).isEqualTo(
                    "Following the answers from step 'app-version' comes back to it: app-version -> other-device -> app-version.");
        });
    }

    @Test
    void unreachable_whenNoRouteFromTheStartReachesAStep() throws Exception
    {
        List<GuideProblem> problems = validate("""
                {"start": "app-version",
                 "steps": {
                   "app-version": {"question": "On 5.2 or later?",
                                   "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]},
                   "orphan":      {"question": "Nobody gets here?",
                                   "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """);

        assertThat(problems).singleElement().satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(GuideProblemType.UNREACHABLE);
            assertThat(problem.stepKey()).isEqualTo("orphan");
            assertThat(problem.message()).isEqualTo("No route from the start step reaches step 'orphan'.");
        });
    }

    @Test
    void storedTree_isCheckedToo() throws Exception
    {
        // A published version's tree: it was valid when it was saved, but one step can never be reached.
        GuideTree stored = JSON.readValue("""
                {"start": "app-version",
                 "steps": {
                   "app-version": {"question": "On 5.2 or later?",
                                   "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]},
                   "orphan":      {"question": "Nobody gets here?",
                                   "answers": [{"key": "yes", "label": "Yes", "outcome": "done"}]}},
                 "outcomes": {"done": {"type": "RESOLVED", "result": "Done", "customerScript": "Done."}}}
                """, GuideTree.class);

        assertThat(validator.validate(stored)).extracting(GuideProblem::type, GuideProblem::stepKey)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(GuideProblemType.UNREACHABLE, "orphan"));
    }

    @Test
    void nullTree_isMissingStart() {
        assertThat(validator.validate((JsonNode) null)).extracting(GuideProblem::type)
                .containsExactly(GuideProblemType.MISSING_START);
    }
}
