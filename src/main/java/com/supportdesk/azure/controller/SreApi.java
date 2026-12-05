package com.supportdesk.azure.controller;

import com.supportdesk.azure.dto.SreDtos.SrePanelDto;
import com.supportdesk.azure.dto.SreDtos.SreUpdateRequest;
import com.supportdesk.common.exception.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

/** HTTP contract for the agent's SRE side (E5-S5, E5-S6). {@link SreController} implements it. */
@RequestMapping("/api/tickets/{number}")
@Tag(name = "Escalation to SRE")
public interface SreApi
{
    @GetMapping("/sre-panel")
    @Operation(summary = "SRE panel",
            description = "Read only: the work item number (plain text, no link), sync state and revision, the "
                    + "incident the ticket follows, SRE state, owner, latest public update, escalation reason and "
                    + "RCA. Nothing here changes Azure. canAskForUpdate and askAgainAt drive Ask SRE for update; "
                    + "canConfirmFix drives Call and confirm.")
    @ApiResponse(responseCode = "200", description = "The panel")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not an AGENT",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "TICKET_NOT_FOUND, or ESCALATION_NOT_FOUND: not escalated",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    SrePanelDto panel(@Parameter(example = "2001") @PathVariable Long number);

    @PostMapping("/sre-update-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Ask SRE for an update",
            description = "Posts a comment to the ticket's work item (through the outbox, so it waits if Azure is "
                    + "down) asking for an update, with the optional note minus customer data. Allowed while the "
                    + "ticket is With SRE and not part of an incident, once an hour. Audited SRE_UPDATE_REQUESTED and "
                    + "shown on the Timeline tab; the Team Leader notification comes with Epic 9. Returns the panel.")
    @ApiResponse(responseCode = "201", description = "Asked; the panel with the new request time")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: note longer than 500 characters",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not an AGENT",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "TICKET_NOT_FOUND, or ESCALATION_NOT_FOUND: not escalated",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "SRE_UPDATE_NOT_ALLOWED: the ticket is not With SRE, or it "
            + "follows an incident (wait for the incident fix)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "SRE_UPDATE_TOO_SOON: asked less than an hour ago; retryAt says "
            + "when it opens again (also retryAfterSeconds and the Retry-After header)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    SrePanelDto askForUpdate(@Parameter(example = "2001") @PathVariable Long number,
                             @Valid @RequestBody(required = false) SreUpdateRequest request);
}
