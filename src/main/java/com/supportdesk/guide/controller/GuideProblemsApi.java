package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideProblemDto;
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

import java.util.List;

/**
 * HTTP contract for reading a stored version's validation problems (E7-S3). Member 2 gets the same list back from
 * every save and blocks a submit on it; this endpoint is for opening a version that is already stored.
 * {@link GuideProblemsController} only implements this and delegates.
 */
@RequestMapping("/api/admin/guides")
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@Tag(name = "Guide validation", description = "What is wrong with a guide version's tree. Guide Admin only.")
public interface GuideProblemsApi
{
    @GetMapping("/{id}/versions/{v}/problems")
    @Operation(summary = "Problems in one guide version",
            description = "The validator's list for the stored tree: missing start, empty question, empty answer, "
                    + "route to a missing step or outcome, loop, unreachable step. An empty list means the version is "
                    + "sound and can be submitted for review.")
    @ApiResponse(responseCode = "200", description = "The problems (may be empty)")
    @ApiResponse(responseCode = "400", description = "REQUEST_ERROR: id or v is not a number",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND: the guide, or that version of it, does not exist",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    List<GuideProblemDto> problems(
            @Parameter(description = "Guide id.", example = "1") @PathVariable Long id,
            @Parameter(description = "Version number, not the version row id.", example = "3")
            @PathVariable("v") int version);
}
