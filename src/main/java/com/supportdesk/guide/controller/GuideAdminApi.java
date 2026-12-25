package com.supportdesk.guide.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.guide.dto.GuideEditorDtos.CreateGuideRequest;
import com.supportdesk.guide.dto.GuideEditorDtos.EditorVersionDto;
import com.supportdesk.guide.dto.GuideEditorDtos.MatchCountDto;
import com.supportdesk.guide.dto.GuideEditorDtos.SaveVersionRequest;
import com.supportdesk.guide.dto.GuideEditorDtos.SubmitRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * HTTP contract for the guide editor (E7-S2). {@link GuideAdminController} only implements this and delegates.
 * Agents only run LIVE versions; everything here works on drafts, and a draft reaches agents only after a Reviewer
 * approves it (Member 4).
 */
@RequestMapping("/api/admin/guides")
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@Tag(name = "Guide editor", description = "Write guides as drafts and send them for review. Guide Admin only.")
public interface GuideAdminApi
{
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "New guide",
            description = "Creates the guide and its version 1 as a DRAFT, with its match rules and tree. Agents do not "
                    + "see it until a version is approved. Audited as GUIDE_DRAFT_CREATED.")
    @ApiResponse(responseCode = "201", description = "The new draft, with any UNREACHABLE steps in problems")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: title, match rules or tree missing",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "GUIDE_TITLE_TAKEN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "GUIDE_HAS_PROBLEMS (problems lists them) or CATEGORY_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    EditorVersionDto createGuide(@Valid @RequestBody CreateGuideRequest request);

    @PostMapping("/{id}/drafts")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "New draft from the live version",
            description = "Copies the LIVE version's tree and match rules into a new DRAFT with the next version "
                    + "number. The LIVE version never changes. Only one version per guide can be open (DRAFT, "
                    + "IN_REVIEW or SCHEDULED). Audited as GUIDE_DRAFT_CREATED.")
    @ApiResponse(responseCode = "201", description = "The new draft")
    @ApiResponse(responseCode = "404", description = "GUIDE_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "GUIDE_DRAFT_ALREADY_OPEN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "GUIDE_HAS_NO_LIVE_VERSION",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    EditorVersionDto createDraft(@Parameter(description = "Guide id.", example = "1") @PathVariable Long id);

    @GetMapping("/{id}/versions/{v}")
    @Operation(summary = "Open a version in the editor",
            description = "Any version, with its tree, match rules, review trail and problems.")
    @ApiResponse(responseCode = "200", description = "The version")
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    EditorVersionDto version(@Parameter(description = "Guide id.", example = "1") @PathVariable Long id,
                             @Parameter(description = "Version number.", example = "3") @PathVariable("v") int version);

    @PutMapping("/{id}/versions/{v}")
    @Operation(summary = "Save a draft",
            description = "Stores the tree (steps, answers, routes, hints, outcomes, start step) and the match rules. "
                    + "Only a DRAFT can be saved. Returns the validator's problems on every save: a tree with a missing "
                    + "start, an empty question or answer, a route to nowhere or a loop is refused with 422 and the "
                    + "list; an UNREACHABLE step or an EMPTY_OUTCOME is saved and listed, and blocks only the submit.")
    @ApiResponse(responseCode = "200", description = "Saved; problems may list UNREACHABLE steps")
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "GUIDE_NOT_DRAFT, or DATA_CONFLICT when another save landed at the same moment",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "GUIDE_HAS_PROBLEMS (problems lists them) or CATEGORY_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    EditorVersionDto save(@Parameter(description = "Guide id.", example = "1") @PathVariable Long id,
                          @Parameter(description = "Version number.", example = "3") @PathVariable("v") int version,
                          @Valid @RequestBody SaveVersionRequest request);

    @GetMapping("/{id}/versions/{v}/match-count")
    @Operation(summary = "How many open tickets would match",
            description = "Open tickets agents would see this version for if it were live, using the version's own "
                    + "match rules: same platform, and one of its error codes or its category.")
    @ApiResponse(responseCode = "200", description = "The counts")
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    MatchCountDto matchCount(@Parameter(description = "Guide id.", example = "1") @PathVariable Long id,
                             @Parameter(description = "Version number.", example = "3") @PathVariable("v") int version);

    @PostMapping("/{id}/versions/{v}/submit")
    @Operation(summary = "Submit for review",
            description = "DRAFT → IN_REVIEW with the author's reason. Refused while the version has any problem. "
                    + "After this the version can no longer be saved. Audited as GUIDE_SUBMITTED.")
    @ApiResponse(responseCode = "200", description = "The version, now IN_REVIEW")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: no reason",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "GUIDE_NOT_DRAFT",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "GUIDE_HAS_PROBLEMS (problems lists them)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    EditorVersionDto submit(@Parameter(description = "Guide id.", example = "1") @PathVariable Long id,
                            @Parameter(description = "Version number.", example = "3") @PathVariable("v") int version,
                            @Valid @RequestBody SubmitRequest request);

    @PostMapping("/{id}/versions/{v}/rollback")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Roll back to a retired version",
            description = "Copies a RETIRED version's tree and match rules into a new DRAFT with the next version "
                    + "number. Nothing changes for agents yet: the draft is submitted and reviewed like any other. "
                    + "Refused while the guide has a version in DRAFT, IN_REVIEW or SCHEDULED. Audited as "
                    + "GUIDE_ROLLED_BACK.")
    @ApiResponse(responseCode = "201", description = "The new draft, based on the retired version")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "GUIDE_NOT_FOUND or GUIDE_VERSION_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "GUIDE_NOT_RETIRED or GUIDE_DRAFT_ALREADY_OPEN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    EditorVersionDto rollback(@Parameter(description = "Guide id.", example = "4") @PathVariable Long id,
                              @Parameter(description = "The RETIRED version to bring back.", example = "1")
                              @PathVariable("v") int version);
}
