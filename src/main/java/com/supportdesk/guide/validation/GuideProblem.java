package com.supportdesk.guide.validation;

import io.swagger.v3.oas.annotations.media.Schema;

/** E7 contract: one problem found in a guide tree. The message is shown to the Guide Admin as it is. */
public record GuideProblem(
        @Schema(description = "What is wrong.", example = "UNREACHABLE") GuideProblemType type,
        @Schema(description = "The step the problem is on; null when it is about the tree itself (MISSING_START).",
                example = "other-device", nullable = true) String stepKey,
        @Schema(description = "What to fix, in one sentence.",
                example = "No route from the start step reaches step 'other-device'.") String message)
{
    public static GuideProblem of(GuideProblemType type, String stepKey, String message)
    {
        return new GuideProblem(type, stepKey, message);
    }
}
