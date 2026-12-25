package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideReviewDtos.DecisionRequest;
import com.supportdesk.guide.dto.GuideReviewDtos.DecisionResultDto;
import com.supportdesk.guide.dto.GuideReviewDtos.DiffView;
import com.supportdesk.guide.dto.GuideReviewDtos.GuideDiffDto;
import com.supportdesk.guide.dto.GuideReviewDtos.ReviewQueueItemDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * HTTP contract for reading a guide change before deciding on it (E7-S5). {@link GuideReviewController} only
 * implements this and delegates. The decision (approve now, approve for later, send back) is E7-S6.
 */
@RequestMapping("/api/review/guides")
@PreAuthorize("hasRole('REVIEWER')")
@Tag(name = "Guide review", description = "Guide versions waiting for a decision, what each one changes, and "
        + "the decision. Reviewer only.")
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
                    + "ROUTE_REMOVED, OUTCOME_CHANGED, OUTCOME_ADDED. An outcome whose type changed has checkThis = true and the "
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

    @PostMapping("/{id}/versions/{v}/decision")
    @Operation(summary = "Decide on a version",
            description = "A version IN_REVIEW (or SCHEDULED, to send it back before it goes live). APPROVE_NOW publishes it: it becomes LIVE, the live version it "
                    + "replaces becomes RETIRED, its match rules become the guide's, and agents' screens are told "
                    + "(GET /api/notifications/stream). Runs already started keep their version. APPROVE_SCHEDULED makes it "
                    + "SCHEDULED until publishAt, when the job publishes it the same way. SEND_BACK returns it to the "
                    + "author as a DRAFT with the note. Nobody approves a version they wrote: that attempt is refused "
                    + "and audited as GUIDE_SELF_APPROVAL_BLOCKED. A version with problems cannot be approved. "
                    + "Audited as GUIDE_PUBLISHED, GUIDE_SCHEDULED or GUIDE_SENT_BACK.")
    @ApiResponse(responseCode = "200", description = "The version after the decision")
    @ApiResponse(responseCode = "400", description = "REVIEW_NOTE_REQUIRED (SEND_BACK without a note), or "
            + "VALIDATION_FAILED (no decision; APPROVE_SCHEDULED without a future publishAt)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "SELF_APPROVAL_BLOCKED (you wrote this version), or FORBIDDEN: "
            + "not a REVIEWER", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "GUIDE_NOT_IN_REVIEW, or DATA_CONFLICT (decided at the same "
            + "moment by someone else)", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "GUIDE_HAS_PROBLEMS (problems lists them)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    DecisionResultDto decide(@Parameter(description = "Guide id.", example = "4") @PathVariable Long id,
                             @Parameter(description = "Version number.", example = "3") @PathVariable("v") int version,
                             @Valid @RequestBody DecisionRequest request);
}
