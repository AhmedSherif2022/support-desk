package com.supportdesk.guide.dto;

import com.supportdesk.guide.enums.GuideChangeType;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * E7-S5: one typed difference between the live version and the proposed one. GuideDiffService builds the list; the
 * Reviewer reads it, and Member 4 may show its size on the decision screen.
 */
public record GuideChange(
        @Schema(description = "What kind of change.", example = "ROUTE_ADDED") GuideChangeType type,
        @Schema(description = "The step it is on; null for a change of the start step or of an outcome.",
                example = "balance", nullable = true) String stepKey,
        @Schema(description = "The answer it is on, for a reworded label or a route.", example = "yes", nullable = true)
        String answerKey,
        @Schema(description = "The outcome it is on, for OUTCOME_CHANGED and OUTCOME_ADDED.", example = "escalate-payments",
                nullable = true) String outcomeKey,
        @Schema(description = "What the live version has; null when the thing is new.",
                example = "outcome 'escalate-payments' (ESCALATE)", nullable = true) String before,
        @Schema(description = "What the proposed version has; null when the thing is gone.",
                example = "step 'blocked'", nullable = true) String after,
        @Schema(description = "The change in one sentence, for the change list.",
                example = "Answer 'yes' on step 'balance' now leads to step 'blocked'.") String message,
        @Schema(description = "True when an outcome's type changed (for example RESOLVED to ESCALATE): agents' tickets "
                + "end differently, so the Reviewer should look at this one closely.") boolean checkThis,
        @Schema(description = "With checkThis: completed runs of this guide that ended at this outcome in the last 30 "
                + "days. Null otherwise.", example = "12", nullable = true) Long runsEndingHere,
        @Schema(description = "True when no route from the start step reaches the step in the proposed version.")
        boolean unreachable)
{
    public static GuideChange step(GuideChangeType type, String stepKey, String before, String after, String message)
    {
        return new GuideChange(type, stepKey, null, null, before, after, message, false, null, false);
    }

    public static GuideChange answer(GuideChangeType type, String stepKey, String answerKey, String before, String after,
                                     String message)
    {
        return new GuideChange(type, stepKey, answerKey, null, before, after, message, false, null, false);
    }

    public static GuideChange outcomeAdded(String outcomeKey, String after, String message)
    {
        return new GuideChange(GuideChangeType.OUTCOME_ADDED, null, null, outcomeKey, null, after, message, false,
                null, false);
    }

    public static GuideChange outcome(String outcomeKey, String before, String after, String message, boolean checkThis)
    {
        return new GuideChange(GuideChangeType.OUTCOME_CHANGED, null, null, outcomeKey, before, after, message,
                checkThis, null, false);
    }

    public GuideChange withRuns(long runs)
    {
        return new GuideChange(type, stepKey, answerKey, outcomeKey, before, after, message, checkThis, runs, unreachable);
    }

    public GuideChange markedUnreachable()
    {
        return new GuideChange(type, stepKey, answerKey, outcomeKey, before, after, message, checkThis, runsEndingHere,
                true);
    }
}
