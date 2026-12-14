package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewDto;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** HTTP contract for previewing a guide version (E7-S4). {@link GuidePreviewController} only delegates. */
@RequestMapping("/api/library/guides")
@PreAuthorize("hasAnyRole('GUIDE_ADMIN', 'REVIEWER')")
@Tag(name = "Guide preview", description = "Click through any guide version as an agent would. Saves nothing. "
        + "Guide Admin and Reviewer.")
public interface GuidePreviewApi
{
    @PostMapping("/{id}/versions/{v}/preview")
    @Operation(summary = "Preview a guide version",
            description = "Follows the given answers from the start step and returns the step to answer next, or the "
                    + "outcome the answers reached. Works on drafts too. No run, answer or audit row is stored.")
    @ApiResponse(responseCode = "200", description = "The current step, or the outcome")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN or a REVIEWER",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "INVALID_GUIDE_ROUTE: an answer does not fit its step, or comes "
            + "after the outcome", content = @Content(schema = @Schema(implementation = ApiError.class)))
    PreviewDto preview(@Parameter(description = "Guide id.", example = "1") @PathVariable Long id,
                       @Parameter(description = "Version number.", example = "3") @PathVariable("v") int version,
                       @Valid @RequestBody PreviewRequest request);
}
