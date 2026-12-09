package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideLibraryDetailDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideLibraryItemDto;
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
 * HTTP contract for the guide library (E7-S1). {@link GuideLibraryController} only implements this and delegates.
 * Read-only for both roles: the Guide Admin authors through /api/admin/**, the Reviewer decides through /api/review/**.
 */
@RequestMapping("/api/library")
@PreAuthorize("hasAnyRole('GUIDE_ADMIN', 'REVIEWER')")
@Tag(name = "Guide library", description = "Read the guides: what agents get today, what is being edited or reviewed, "
        + "and how the runs ended. Guide Admin and Reviewer.")
public interface GuideLibraryApi
{
    @GetMapping("/guides")
    @Operation(summary = "The guide library",
            description = "Every guide, alphabetically, with its match rules (category, platforms, error codes), its "
                    + "live version, the version being edited or reviewed, its runs and its resolve rate. "
                    + "resolveRatePercent is null until a run has finished with an outcome.")
    @ApiResponse(responseCode = "200", description = "Every guide (may be empty)")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN or a REVIEWER",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    List<GuideLibraryItemDto> library();

    @GetMapping("/guides/{id}")
    @Operation(summary = "One guide, read-only",
            description = "The guide with its match rules, runs and resolve rate, plus the full tree and the validation "
                    + "problems of its live version and of the version being edited or reviewed. A Reviewer reads a "
                    + "guide here; nothing on this endpoint changes it.")
    @ApiResponse(responseCode = "200", description = "The guide")
    @ApiResponse(responseCode = "400", description = "REQUEST_ERROR: id is not a number",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN or a REVIEWER",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    GuideLibraryDetailDto guide(
            @Parameter(description = "Guide id, from the library.", example = "1") @PathVariable Long id);
}
