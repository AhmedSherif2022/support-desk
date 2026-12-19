package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideAnalyticsDtos.GuideAnalyticsDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * HTTP contract for the Guide Admin's analytics screen (E8-S2). {@link GuideAnalyticsController} only implements this
 * and delegates. Read-only: it never changes a guide.
 */
@RequestMapping("/api/admin/guide-analytics")
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@Tag(name = "Guide analytics", description = "Where the guides fail: how each guide's runs ended, the guide to fix "
        + "next, the error codes no live guide covers, and the steps runs stop on. Guide Admin only.")
public interface GuideAnalyticsApi
{
    @GetMapping
    @Operation(summary = "Guide analytics",
            description = "Every guide with a run started in the window, most runs first, with its runs, the share "
                    + "resolved on the call, and how many escalated, went to follow-up or were abandoned. A run is "
                    + "abandoned when it finished without an outcome, or when it is still open 30 minutes after it "
                    + "started. "
                    + "verdict names the guide to fix next: the highest escalation rate plus abandon rate among the "
                    + "guides with at least 5 runs, with the step most of its abandoned or escalated runs stopped on; "
                    + "null when no guide has 5 runs. "
                    + "errorCodesWithoutGuide lists the codes in detected_error_events in the window that no LIVE guide "
                    + "lists, with their event counts. abandonedSteps ranks the step each abandoned run stopped on. "
                    + "Runs are counted on the guide version they are pinned to, so a publish mid-window never moves a "
                    + "run to another guide.")
    @ApiResponse(responseCode = "200", description = "The analytics for the window")
    @ApiResponse(responseCode = "400", description = "REQUEST_ERROR: days is not a number, or is not between 1 and 365",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    GuideAnalyticsDto analytics(
            @Parameter(description = "How many days back to count, from today. 1 to 365.",
                    example = "30") @RequestParam(defaultValue = "30") int days);
}
