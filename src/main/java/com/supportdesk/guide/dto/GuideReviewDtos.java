package com.supportdesk.guide.dto;

import com.supportdesk.guide.dto.GuideLibraryDtos.MatchRulesDto;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.enums.GuideVersionState;
import com.supportdesk.guide.enums.ReviewDecision;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** E7-S5: what the Reviewer reads before deciding. Read-only. */
public final class GuideReviewDtos
{
    private GuideReviewDtos()
    {
    }

    @Schema(enumAsRef = true, description = "How much of the two versions the diff returns.\n"
            + "- CHANGES: the header and the typed change list only\n"
            + "- WHOLE: also every step and outcome side by side, live next to proposed")
    public enum DiffView
    {
        CHANGES,
        WHOLE
    }

    @Schema(enumAsRef = true, description = "How a step or outcome differs between the live and the proposed version.\n"
            + "- ADDED: only in the proposed version\n"
            + "- REMOVED: only in the live version\n"
            + "- CHANGED: in both, different\n"
            + "- UNCHANGED: in both, the same")
    public enum RowStatus
    {
        ADDED,
        REMOVED,
        CHANGED,
        UNCHANGED
    }

    /** E7-S6: what the Reviewer decides on a version IN_REVIEW. */
    public record DecisionRequest(
            @NotNull @Schema(example = "APPROVE_NOW") ReviewDecision decision,
            @Schema(description = "APPROVE_SCHEDULED only: when the version goes live. Must be in the future.",
                    example = "2026-12-20T07:00:00Z", nullable = true) Instant publishAt,
            @Size(max = 1000) @Schema(description = "Required for SEND_BACK: what the author should change. "
                    + "Optional on approval.", example = "Ask about the network before escalating.", nullable = true)
            String note,
            @Schema(description = "The submittedAt of the diff you read. Send it, so a version that was changed and "
                    + "submitted again meanwhile is refused with 409 instead of being approved unseen.", nullable = true)
            Instant submittedAt)
    {
    }

    /** E7-S6: the version after the decision. */
    public record DecisionResultDto(
            @Schema(example = "4") Long guideId,
            @Schema(example = "Payment declined by issuer") String title,
            @Schema(example = "3") int versionNumber,
            @Schema(description = "LIVE after APPROVE_NOW, SCHEDULED after APPROVE_SCHEDULED, DRAFT after SEND_BACK.")
            GuideVersionState state,
            @Schema(description = "When a SCHEDULED version goes live.", nullable = true) Instant publishAt,
            @Schema(description = "When it went live.", nullable = true) Instant publishedAt,
            @Schema(description = "The version this publish retired; null when nothing was live.", example = "1",
                    nullable = true) Integer retiredVersion,
            @Schema(example = "mona.hassan") String reviewedBy,
            @Schema(nullable = true) String reviewNote)
    {
    }

    public record ReviewQueueItemDto(
            @Schema(example = "4") Long guideId,
            @Schema(example = "Payment declined by issuer") String title,
            @Schema(description = "The version waiting for a decision.", example = "3") int versionNumber,
            @Schema(description = "The version agents run today; null for a guide never published.", example = "1",
                    nullable = true) Integer liveVersion,
            @Schema(description = "Username of the author; null for a version from before E7.", example = "youssef.waleed",
                    nullable = true) String author,
            @Schema(description = "Why the author changed the guide.") String changeReason,
            @Schema(description = "When it was submitted. The queue is oldest first.") Instant submittedAt,
            @Schema(description = "How many typed changes the diff lists.", example = "4") int changeCount,
            @Schema(description = "How many of them changed an outcome's type.", example = "0") int checkThisCount)
    {
    }

    public record ReviewScopeDto(
            @Schema(description = "Runs of this guide started in the last 30 days.", example = "37") long runsLast30Days,
            @Schema(description = "How agents are matched to the guide today; null for a guide never published.",
                    nullable = true) MatchRulesDto liveMatchRules,
            @Schema(description = "How they will be matched once the proposed version is live.")
            MatchRulesDto proposedMatchRules,
            @Schema(description = "True when the category, platforms or error codes differ.") boolean matchRulesChanged)
    {
    }

    public record DiffHeaderDto(
            @Schema(example = "4") Long guideId,
            @Schema(example = "Payment declined by issuer") String title,
            @Schema(example = "3") int versionNumber,
            @Schema(example = "IN_REVIEW") GuideVersionState state,
            @Schema(description = "The live version compared against; null for a guide never published (then every "
                    + "step is STEP_ADDED).", example = "1", nullable = true) Integer liveVersion,
            @Schema(example = "youssef.waleed", nullable = true) String author,
            @Schema(description = "The author's reason.", nullable = true) String changeReason,
            @Schema(nullable = true) Instant submittedAt,
            @Schema(example = "4") int changeCount,
            @Schema(example = "0") int checkThisCount,
            @Schema(description = "Steps no route from the start reaches in the proposed version.")
            List<String> unreachableSteps,
            ReviewScopeDto scope)
    {
    }

    public record StepRowDto(
            @Schema(example = "balance") String key,
            RowStatus status,
            @Schema(description = "True when the proposed version cannot reach this step.") boolean unreachable,
            @Schema(description = "The live step; null when ADDED.", nullable = true) GuideTree.Step live,
            @Schema(description = "The proposed step; null when REMOVED.", nullable = true) GuideTree.Step proposed)
    {
    }

    public record OutcomeRowDto(
            @Schema(example = "escalate-payments") String key,
            RowStatus status,
            @Schema(description = "True when the outcome's type changed.") boolean checkThis,
            @Schema(description = "With checkThis: runs that ended here in the last 30 days.", nullable = true)
            Long runsEndingHere,
            @Schema(nullable = true) GuideTree.Outcome live,
            @Schema(nullable = true) GuideTree.Outcome proposed)
    {
    }

    public record GuideDiffDto(
            DiffHeaderDto header,
            DiffView view,
            @Schema(description = "Every typed change, in the order of the proposed guide (start, then steps from the "
                    + "start step, then outcomes).") List<GuideChange> changes,
            @Schema(description = "WHOLE only: the start step of each version.", nullable = true) String liveStart,
            @Schema(description = "WHOLE only.", nullable = true) String proposedStart,
            @Schema(description = "WHOLE only: every step of both versions, side by side. Null for CHANGES.",
                    nullable = true) List<StepRowDto> steps,
            @Schema(description = "WHOLE only: every outcome of both versions, side by side. Null for CHANGES.",
                    nullable = true) List<OutcomeRowDto> outcomes)
    {
    }
}
