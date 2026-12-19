package com.supportdesk.guide.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/** E8-S2: what the Guide Admin's analytics screen shows: how each guide's runs ended, which guide to fix next, the
 * error codes no live guide covers, and the steps runs stop on. Read-only. */
public final class GuideAnalyticsDtos
{
    private GuideAnalyticsDtos()
    {
    }

    @Schema(description = "One guide's runs in the window, and how they ended.")
    public record GuideAnalyticsRowDto(
            @Schema(example = "1") Long guideId,
            @Schema(example = "Login failed: server error") String guideTitle,
            @Schema(description = "Runs of any version of the guide started in the window.", example = "24") long runs,
            @Schema(description = "Runs that finished with the RESOLVED outcome.", example = "15") long resolved,
            @Schema(description = "resolved out of runs, 0 to 1, rounded to three places.", example = "0.625")
            double resolvedShare,
            @Schema(description = "Runs that finished with the ESCALATE outcome.", example = "4") long escalated,
            @Schema(description = "Runs that finished with the FOLLOW_UP outcome.", example = "2") long followUp,
            @Schema(description = "Finished without an outcome, or still open after 30 minutes.", example = "3")
            long abandoned,
            @Schema(description = "escalated out of runs, 0 to 1, rounded to three places.", example = "0.167")
            double escalationRate,
            @Schema(description = "abandoned out of runs, 0 to 1, rounded to three places.", example = "0.125")
            double abandonRate)
    {
    }

    @Schema(description = "The step most of a guide's abandoned or escalated runs stopped on.")
    public record WorstStepDto(
            @Schema(description = "The step key as it reads in the guide's tree.", example = "check-router")
            String stepKey,
            @Schema(description = "The step's question on the version the runs were pinned to.", nullable = true,
                    example = "Is the customer's router restarting?") String question,
            @Schema(description = "Runs that stopped here after finishing without an outcome or still open.",
                    example = "2") long abandoned,
            @Schema(description = "Runs that escalated from this step.", example = "3") long escalated,
            @Schema(description = "abandoned + escalated: every run this step ended.", example = "5") long ended)
    {
    }

    @Schema(description = "The guide to fix next: the highest escalation rate plus abandon rate among the guides with "
            + "at least 5 runs in the window, and the step most of its failing runs stopped on.")
    public record FixNextDto(
            @Schema(example = "1") Long guideId,
            @Schema(example = "Login failed: server error") String guideTitle,
            @Schema(example = "24") long runs,
            @Schema(example = "4") long escalated,
            @Schema(example = "3") long abandoned,
            @Schema(description = "escalated out of runs, 0 to 1.", example = "0.167") double escalationRate,
            @Schema(description = "abandoned out of runs, 0 to 1.", example = "0.125") double abandonRate,
            @Schema(description = "Where most of the guide's abandoned or escalated runs ended; null when none did.",
                    nullable = true) WorstStepDto worstStep)
    {
    }

    @Schema(description = "An error code customers hit in the window that no live guide lists.")
    public record ErrorCodeWithoutGuideDto(
            @Schema(example = "ERR_NEW_777") String errorCode,
            @Schema(description = "Error rows with this code in the window.", example = "12") long events)
    {
    }

    @Schema(description = "A step that runs stopped on, and how many abandoned runs stopped there.")
    public record AbandonedStepDto(
            @Schema(example = "1") Long guideId,
            @Schema(example = "Login failed: server error") String guideTitle,
            @Schema(example = "check-router") String stepKey,
            @Schema(description = "The step's question on the version the runs were pinned to.", nullable = true,
                    example = "Is the customer's router restarting?") String question,
            @Schema(description = "Abandoned runs that stopped on this step.", example = "2") long abandoned)
    {
    }

    @Schema(description = "The Guide Admin's analytics: every guide with runs in the window, the guide to fix next, "
            + "the error codes with no live guide, and the steps runs stop on.")
    public record GuideAnalyticsDto(
            @Schema(description = "The window asked for, in days.", example = "30") int days,
            @Schema(description = "Start of the window: runs started at or after this time are counted.") Instant from,
            @Schema(description = "When the numbers were read.") Instant to,
            @Schema(description = "The guide to fix next; null when no guide has 5 runs in the window.", nullable = true)
            FixNextDto verdict,
            @Schema(description = "Guides with at least one run in the window, most runs first.")
            List<GuideAnalyticsRowDto> guides,
            @Schema(description = "Error codes with events in the window that no LIVE guide lists, most events first.")
            List<ErrorCodeWithoutGuideDto> errorCodesWithoutGuide,
            @Schema(description = "Every step an abandoned run stopped on, most abandoned runs first.")
            List<AbandonedStepDto> abandonedSteps)
    {
    }
}
