package com.supportdesk.guide.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportdesk.guide.entity.GuideTree;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * E7-S3: reads a guide tree and says what is wrong with it. Pure: no database, no request, no state, so Member 2 can
 * call it on every save and Member 4 before a publish.
 *
 * <p>Why the JsonNode overload matters: {@link GuideTree} refuses to be built from a broken tree (its constructor
 * throws), so a guide whose start step is missing or whose answers loop never becomes a GuideTree. The editor sends
 * JSON, and this class checks that JSON before it is parsed.
 */
@Service
@RequiredArgsConstructor
public class GuideTreeValidator implements GuideValidator
{
    /** What a run can store: troubleshooting_answers and the run's outcome_key, then ticket_contacts.note. */
    private static final int MAX_KEY = 60;
    private static final int MAX_SCRIPT = 2000 - "Told customer: ".length();

    private final ObjectMapper objectMapper;

    @Override
    public List<GuideProblem> validate(GuideTree tree)
    {
        return tree == null
                ? List.of(GuideProblem.of(GuideProblemType.MISSING_START, null, "The guide has no tree."))
                : validate(objectMapper.valueToTree(tree));
    }

    @Override
    public List<GuideProblem> validate(JsonNode tree)
    {
        List<GuideProblem> problems = new ArrayList<>();
        if (tree == null || !tree.isObject()) {
            problems.add(GuideProblem.of(GuideProblemType.MISSING_START, null,
                    "The guide has no tree: send start, steps and outcomes."));
            return problems;
        }

        Map<String, JsonNode> steps = children(tree.get("steps"));
        Set<String> outcomes = children(tree.get("outcomes")).keySet();
        String start = text(tree.get("start"));
        boolean startExists = start != null && steps.containsKey(start);

        if (!startExists) {
            problems.add(GuideProblem.of(GuideProblemType.MISSING_START, null, start == null
                    ? "The guide has no start step."
                    : "The start step '" + start + "' does not exist."));
        }
        for (Map.Entry<String, JsonNode> step : steps.entrySet()) {
            problems.addAll(stepProblems(step.getKey(), step.getValue(), steps.keySet(), outcomes));
        }
        children(tree.get("outcomes")).forEach((key, outcome) -> problems.addAll(outcomeProblems(key, outcome)));
        problems.addAll(loopProblems(steps));
        if (startExists) {
            // Without a start step every step would be unreachable, which only repeats MISSING_START.
            problems.addAll(unreachableProblems(start, steps));
        }
        return problems;
    }

    /** The agent reads the script to the customer and it is logged on the ticket: a run cannot store an overlong one. */
    private static List<GuideProblem> outcomeProblems(String key, JsonNode outcome)
    {
        List<GuideProblem> problems = new ArrayList<>();
        String script = text(outcome.get("customerScript"));
        if (text(outcome.get("result")) == null || script == null) {
            problems.add(GuideProblem.of(GuideProblemType.EMPTY_OUTCOME, null,
                    "Outcome '" + key + "' needs a result text and a customer script."));
        }
        if (script != null && script.length() > MAX_SCRIPT) {
            problems.add(GuideProblem.of(GuideProblemType.TOO_LONG, null, "The customer script of outcome '" + key
                    + "' is longer than " + MAX_SCRIPT + " characters."));
        }
        String scriptAr = text(outcome.get("customerScriptAr"));
        if (scriptAr != null && scriptAr.length() > MAX_SCRIPT) {
            problems.add(GuideProblem.of(GuideProblemType.TOO_LONG, null, "The Arabic customer script of outcome '" + key
                    + "' is longer than " + MAX_SCRIPT + " characters."));
        }
        tooLong("Outcome", key, null).ifPresent(problems::add);
        return problems;
    }

    private static Optional<GuideProblem> tooLong(String what, String key, String stepKey)
    {
        return key.length() <= MAX_KEY ? Optional.empty() : Optional.of(GuideProblem.of(GuideProblemType.TOO_LONG,
                stepKey, what + " key '" + key + "' is longer than " + MAX_KEY + " characters."));
    }

    private static List<GuideProblem> stepProblems(String key, JsonNode step, Set<String> stepKeys, Set<String> outcomeKeys)
    {
        List<GuideProblem> problems = new ArrayList<>();
        tooLong("Step", key, key).ifPresent(problems::add);
        if (text(step.get("question")) == null) {
            problems.add(GuideProblem.of(GuideProblemType.EMPTY_QUESTION, key, "Step '" + key + "' has no question."));
        }
        JsonNode answers = step.get("answers");
        if (answers == null || !answers.isArray() || answers.isEmpty()) {
            problems.add(GuideProblem.of(GuideProblemType.EMPTY_ANSWER, key, "Step '" + key + "' has no answers."));
            return problems;
        }
        for (JsonNode answer : answers) {
            String answerKey = text(answer.get("key"));
            if (answerKey == null || text(answer.get("label")) == null) {
                problems.add(GuideProblem.of(GuideProblemType.EMPTY_ANSWER, key,
                        "Step '" + key + "' has an answer without a key or a label."));
                continue;
            }
            tooLong("Answer", answerKey, key).ifPresent(problems::add);
            String next = text(answer.get("next"));
            String outcome = text(answer.get("outcome"));
            if (next == null && outcome == null) {
                problems.add(GuideProblem.of(GuideProblemType.MISSING_TARGET, key, "Answer '" + answerKey
                        + "' on step '" + key + "' leads nowhere: it needs a next step or an outcome."));
            } else if (next != null && !stepKeys.contains(next)) {
                problems.add(GuideProblem.of(GuideProblemType.MISSING_TARGET, key, "Answer '" + answerKey
                        + "' on step '" + key + "' leads to step '" + next + "', which does not exist."));
            } else if (outcome != null && !outcomeKeys.contains(outcome)) {
                problems.add(GuideProblem.of(GuideProblemType.MISSING_TARGET, key, "Answer '" + answerKey
                        + "' on step '" + key + "' leads to outcome '" + outcome + "', which does not exist."));
            }
        }
        return problems;
    }

    /** Depth-first over the step graph; a step already on the path is a loop. One problem per loop found. */
    private static List<GuideProblem> loopProblems(Map<String, JsonNode> steps)
    {
        List<GuideProblem> problems = new ArrayList<>();
        Set<String> finished = new LinkedHashSet<>();
        for (String key : steps.keySet()) {
            follow(key, steps, new ArrayDeque<>(), finished, problems);
        }
        return problems;
    }

    private static void follow(String key, Map<String, JsonNode> steps, Deque<String> path, Set<String> finished,
                               List<GuideProblem> problems)
    {
        if (finished.contains(key)) {
            return;
        }
        if (path.contains(key)) {
            List<String> cycle = new ArrayList<>(path);
            cycle = cycle.subList(cycle.indexOf(key), cycle.size());
            problems.add(GuideProblem.of(GuideProblemType.LOOP, key, "Following the answers from step '" + key
                    + "' comes back to it: " + String.join(" -> ", cycle) + " -> " + key + "."));
            return;
        }
        path.addLast(key);
        for (String next : nextSteps(steps.get(key), steps.keySet())) {
            follow(next, steps, path, finished, problems);
        }
        path.removeLast();
        finished.add(key);
    }

    private static List<GuideProblem> unreachableProblems(String start, Map<String, JsonNode> steps)
    {
        Set<String> reached = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(start);
        reached.add(start);
        while (!queue.isEmpty()) {
            for (String next : nextSteps(steps.get(queue.removeFirst()), steps.keySet())) {
                if (reached.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        List<GuideProblem> problems = new ArrayList<>();
        for (String key : steps.keySet()) {
            if (!reached.contains(key)) {
                problems.add(GuideProblem.of(GuideProblemType.UNREACHABLE, key,
                        "No route from the start step reaches step '" + key + "'."));
            }
        }
        return problems;
    }

    /** The steps an answer leads to, in the order the answers are written. A missing target is not followed. */
    private static List<String> nextSteps(JsonNode step, Set<String> stepKeys)
    {
        List<String> next = new ArrayList<>();
        JsonNode answers = step.get("answers");
        if (answers != null && answers.isArray()) {
            for (JsonNode answer : answers) {
                String target = text(answer.get("next"));
                if (target != null && stepKeys.contains(target)) {
                    next.add(target);
                }
            }
        }
        return next;
    }

    private static Map<String, JsonNode> children(JsonNode node)
    {
        Map<String, JsonNode> children = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(child -> children.put(child.getKey(), child.getValue()));
        }
        return children;
    }

    private static String text(JsonNode node)
    {
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.asText("").trim();
        return value.isEmpty() ? null : value;
    }
}
