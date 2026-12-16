package com.supportdesk.monitor.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.monitor.dto.TriageDtos.TriageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@RequestMapping("/api/admin/triage")
@Tag(name = "Triage", description = "Guide Admin: tickets from error codes that have no rule yet (E8-S1)")
public interface TriageApi
{
    @GetMapping
    @Operation(summary = "Open triage tickets, grouped by error code",
            description = "When the monitor job meets an error code with no error rule, it opens a ticket in Triage "
                    + "(category Unclassified / Unknown error) instead of the agent queue. Triage tickets are not "
                    + "grouped into incidents, not counted by Service health, not escalated and get no SLA warnings. "
                    + "A repeat of the same code for the same customer joins the open ticket. An agent can still find "
                    + "the ticket through customer search and work or escalate it. Groups with the most tickets come "
                    + "first.")
    @ApiResponse(responseCode = "200", description = "The triage groups (empty when nothing waits)")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    TriageResponse list();
}
