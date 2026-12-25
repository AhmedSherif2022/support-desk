package com.supportdesk.guide.dto;

import com.supportdesk.customer.enums.Platform;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.validation.GuideProblemType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** E7-S1: what the guide library shows. Read-only, for the Guide Admin and the Reviewer. */
public final class GuideLibraryDtos
{
    private GuideLibraryDtos()
    {
    }

    public record MatchRulesDto(
            @Schema(description = "The sub-category the guide troubleshoots.", example = "LOGIN_FAILED")
            String categoryCode,
            @Schema(example = "Login problems") String categoryName,
            @Schema(description = "The platforms the guide is recommended on.", example = "[\"MOBILE\", \"WEB\"]")
            Set<Platform> platforms,
            @Schema(description = "The error codes that put this guide ahead of a plain category match.",
                    example = "[\"ERR_AUTH_503\"]") Set<String> errorCodes)
    {
    }

    public record GuideLibraryItemDto(
            @Schema(example = "1") Long id,
            @Schema(example = "Login failed: server error") String title,
            @Schema(description = "One line for the library list; null when the guide has none.",
                    example = "What to check when the app will not sign the customer in.", nullable = true)
            String description,
            @Schema(description = "How the guide is recommended to agents today.") MatchRulesDto matchRules,
            @Schema(description = "The version agents run today; null when the guide was never published.",
                    example = "2", nullable = true) Integer liveVersion,
            @Schema(description = "The version being edited or reviewed; null when none is open.",
                    example = "3", nullable = true) Integer openVersion,
            @Schema(description = "DRAFT, IN_REVIEW or SCHEDULED. Null when no version is open.", nullable = true)
            GuideVersionState openVersionState,
            @Schema(description = "Every run of every version of this guide.", example = "24") long runs,
            @Schema(description = "Runs that finished with an outcome applied.", example = "20") long completedRuns,
            @Schema(description = "RESOLVED runs out of completedRuns, rounded. Null until a run has finished.",
                    example = "65", nullable = true) Integer resolveRatePercent)
    {
    }

    public record GuideProblemDto(
            @Schema(description = "What is wrong.", example = "UNREACHABLE") GuideProblemType type,
            @Schema(description = "The step the problem is on; null when it is about the tree itself.",
                    example = "other-device", nullable = true) String stepKey,
            @Schema(description = "What to fix, in one sentence.",
                    example = "No route from the start step reaches step 'other-device'.") String message)
    {
    }

    public record GuideVersionViewDto(
            @Schema(example = "7") Long versionId,
            @Schema(example = "2") int versionNumber,
            @Schema(description = "DRAFT, IN_REVIEW, SCHEDULED, LIVE or RETIRED.", example = "LIVE")
            GuideVersionState state,
            @Schema(description = "When this version became live; null for a version that never was.",
                    nullable = true) Instant publishedAt,
            @Schema(description = "The decision tree the editor edits and the validator reads.") GuideTree tree,
            @Schema(description = "What is wrong with the tree; empty when it is sound.") List<GuideProblemDto> problems)
    {
    }

    public record GuideLibraryDetailDto(
            @Schema(example = "1") Long id,
            @Schema(example = "Login failed: server error") String title,
            @Schema(description = "One line for the library list; null when the guide has none.", nullable = true)
            String description,
            @Schema(description = "How the guide is recommended to agents today.") MatchRulesDto matchRules,
            @Schema(description = "Every run of every version of this guide.", example = "24") long runs,
            @Schema(description = "Runs that finished with an outcome applied.", example = "20") long completedRuns,
            @Schema(description = "RESOLVED runs out of completedRuns, rounded. Null until a run has finished.",
                    example = "65", nullable = true) Integer resolveRatePercent,
            @Schema(description = "The version agents run today; null when the guide was never published.",
                    nullable = true) GuideVersionViewDto liveVersion,
            @Schema(description = "The version being edited or reviewed; null when none is open.",
                    nullable = true) GuideVersionViewDto openVersion,
            @Schema(description = "Every version, newest first. A RETIRED one can be rolled back to.")
            List<GuideVersionRowDto> versions)
    {
    }

    public record GuideVersionRowDto(
            @Schema(example = "2") int versionNumber,
            @Schema(example = "RETIRED") GuideVersionState state,
            @Schema(description = "When it became live; null for a version that never was.", nullable = true)
            Instant publishedAt)
    {
    }
}
