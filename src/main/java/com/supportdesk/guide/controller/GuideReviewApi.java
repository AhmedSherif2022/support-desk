package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideReviewDtos.DiffView;
import com.supportdesk.guide.dto.GuideReviewDtos.GuideDiffDto;
import com.supportdesk.guide.dto.GuideReviewDtos.ReviewQueueItemDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * HTTP contract for reading a guide change before deciding on it (E7-S5). {@link GuideReviewController} only
 * implements this and delegates. Read-only; the decision itself (approve, schedule, send back) is Member 4's.
 */
@RequestMapping("/api/review/guides")
@PreAuthorize("hasRole('REVIEWER')")
@Tag(name = "Guide review", description = "Guide versions waiting for a decision, and what each one changes. "
        + "Reviewer only.")
public interface GuideReviewApi
{
    @GetMapping
    @Operation(summary = "Guides waiting for review",
            description = "Every version IN_REVIEW, oldest submit first, with its author, reason and how many changes "
                    + "it makes compared with the live version.")
    @ApiResponse(responseCode = "200", description = "The queue (may be empty)")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a REVIEWER",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    List<ReviewQueueItemDto> queue();

    @GetMapping("/{id}/versions/{v}/diff")
    @Operation(summary = "What a version changes",
            description = "The version against the guide's live version. The header has the change count, the "
                    + "author's reason and the scope (runs in the last 30 days, live and proposed match rules). "
                    + "changes lists each typed change: STEP_ADDED, STEP_REMOVED, STEP_REWORDED, ROUTE_ADDED, "
                    + "ROUTE_REMOVED, OUTCOME_CHANGED. An outcome whose type changed has checkThis = true and the "
                    + "runs that ended there in the last 30 days. Steps the version can no longer reach are marked. "
                    + "view=WHOLE also returns every step and outcome of both versions side by side.")
    @ApiResponse(responseCode = "200", description = "The diff")
    @ApiResponse(responseCode = "400", description = "REQUEST_ERROR: view is not CHANGES or WHOLE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a REVIEWER",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    GuideDiffDto diff(@Parameter(description = "Guide id.", example = "4") @PathVariable Long id,
                      @Parameter(description = "Version number to review.", example = "3") @PathVariable("v") int version,
                      @Parameter(description = "CHANGES (default): header and change list. WHOLE: also both "
                              + "versions side by side.") @RequestParam(defaultValue = "CHANGES") DiffView view);
}
