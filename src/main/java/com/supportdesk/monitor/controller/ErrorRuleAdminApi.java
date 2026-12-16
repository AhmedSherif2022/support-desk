package com.supportdesk.monitor.controller;

import com.supportdesk.common.exception.ApiError;
import com.supportdesk.monitor.dto.ErrorRuleDtos.CreateErrorRuleRequest;
import com.supportdesk.monitor.dto.ErrorRuleDtos.ErrorRuleDto;
import com.supportdesk.monitor.dto.ErrorRuleDtos.RuleSavedDto;
import com.supportdesk.monitor.dto.ErrorRuleDtos.UpdateErrorRuleRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.List;

@RequestMapping("/api/admin/error-rules")
@Tag(name = "Error rules", description = "Guide Admin: how an error code becomes a ticket; Map to a rule from Triage "
        + "(E8-S1, E8-S4)")
public interface ErrorRuleAdminApi
{
    @GetMapping
    @Operation(summary = "Every error rule",
            description = "Active and inactive rules by error code, each with its error rows in the last 7 days and "
                    + "its open tickets.")
    @ApiResponse(responseCode = "200", description = "The rules")
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    List<ErrorRuleDto> list();

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Map an error code to a rule",
            description = "Creates the rule, then, in the same transaction, every open triage ticket with that code "
                    + "takes the category, issue (as its title) and priority, starts its SLA now and moves to the agent "
                    + "queue; an OPEN incident for the code and platform picks it up. Later errors with the code make "
                    + "normal tickets. Audited as ERROR_RULE_CREATED with the moved ticket numbers.")
    @ApiResponse(responseCode = "201", description = "The rule and the tickets it moved")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERROR_RULE_EXISTS: the code already has a rule; edit it",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CATEGORY_NOT_FOUND: no active category with that code",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    RuleSavedDto create(@Valid @RequestBody CreateErrorRuleRequest request);

    @PutMapping("/{errorCode}")
    @Operation(summary = "Edit, deactivate or turn on an error rule",
            description = "Changes apply to tickets made from now on. active = false sends later errors with the code to "
                    + "Triage. When the rule is active after the change, the code's open triage tickets move to the "
                    + "queue. Audited as ERROR_RULE_UPDATED with before and after.")
    @ApiResponse(responseCode = "200", description = "The rule and any tickets it moved")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: not a GUIDE_ADMIN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ERROR_RULE_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CATEGORY_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    RuleSavedDto update(@Parameter(example = "ERR_NEW_777") @PathVariable String errorCode,
                        @Valid @RequestBody UpdateErrorRuleRequest request);
}
