package com.supportdesk.notification.controller;

import com.supportdesk.common.dto.PageResponse;
import com.supportdesk.common.exception.ApiError;
import com.supportdesk.notification.dto.NotificationDtos.NotificationDto;
import com.supportdesk.notification.dto.NotificationDtos.NotificationSummaryDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/** HTTP contract for in-app notifications (E9-S1). {@link NotificationController} only implements this. */
@RequestMapping("/api/notifications")
@Tag(name = "Notifications", description = "What changed and needs me. Every logged-in user, and only their own.")
public interface NotificationApi
{
    @GetMapping
    @Operation(summary = "Open my notifications",
            description = "Newest first. **Opening the list marks them read**: asking for the first page (page=0) marks "
                    + "all my notifications read, so the badge goes to 0. Call it only when the user opens the list; use "
                    + "/api/notifications/summary for the badge. In the answer, unread=true marks the ones that were "
                    + "new. Each row opens its ticketNumber, incidentId or guideId. "
                    + "Paging: page (from 0), size (default 20, max 100); sort is ignored.")
    @ApiResponse(responseCode = "200", description = "One page of my notifications (empty when there are none)")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    PageResponse<NotificationDto> open(@ParameterObject @PageableDefault(size = 20) Pageable pageable);

    @GetMapping("/summary")
    @Operation(summary = "Unread count and the latest 4 unread",
            description = "For the nav badge and Home. Marks nothing read.")
    @ApiResponse(responseCode = "200", description = "The count and the latest unread notifications")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    NotificationSummaryDto summary();
}
