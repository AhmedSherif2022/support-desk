package com.supportdesk.platform.controller;

import com.supportdesk.platform.dto.HealthDtos.HealthDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;

/** This backend's own health. The bank's services on the agent's home screen are GET /api/service-health. */
@Tag(name = "Platform health", description = "Is this backend working: database, Azure DevOps and background jobs.")
public interface HealthApi
{
    @GetMapping("/health")
    @SecurityRequirements                                  // public: no token
    @Operation(summary = "Health of the backend",
            description = "Public. Reports the database, whether Azure DevOps can be reached, and every background job "
                    + "(E10-S2). Each check opens a database connection, so calling it every few minutes keeps a "
                    + "sleeping Neon database awake.")
    @ApiResponse(responseCode = "200", description = "UP, or DEGRADED: Azure DevOps or a job has a problem and agents can still work")
    @ApiResponse(responseCode = "503", description = "DOWN: the database cannot be reached",
            content = @Content(schema = @Schema(implementation = HealthDto.class)))
    ResponseEntity<HealthDto> health();
}
