package com.supportdesk.notification.controller;

import com.supportdesk.common.exception.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** HTTP contract for real-time delivery (E9-S2). {@link NotificationStreamController} only implements this. */
@Tag(name = "Notifications")
public interface NotificationStreamApi
{
    @GetMapping(value = "/api/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Live notifications and guide updates",
            description = "One server-sent-events stream per open screen. It starts with a 'connected' comment, whose "
                    + "event id is where this stream starts from, and sends:\n"
                    + "- `notification`: a new notification of mine, the same JSON as in the list. Its event id is the "
                    + "notification's id.\n"
                    + "- `guide-updated` (AGENT only): guideId, title, versionNumber and publishedAt of a guide version "
                    + "that went live, so the screen asks for its recommendations again. It has no event id.\n"
                    + "- a 'heartbeat' comment every 25 seconds; ignore it.\n\n"
                    + "**Reconnect** whenever the stream ends (after 30 minutes at the latest) and send the last event "
                    + "id you received in `Last-Event-ID`: everything missed since then comes first. A notification can "
                    + "arrive twice, so skip an id you already have. Nothing here marks anything read. Logging out ends "
                    + "the stream.\n\n"
                    + "Send the token in the Authorization header (read the stream with fetch, not EventSource); never "
                    + "put it in the URL.")
    @ApiResponse(responseCode = "200", description = "The stream (text/event-stream)")
    @ApiResponse(responseCode = "400", description = "REQUEST_ERROR: Last-Event-ID is not a number",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED: no token, or it expired",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApiError.class)))
    SseEmitter stream(
            @Parameter(description = "On a reconnect: the last event id received. Leave it out the first time.",
                    example = "41")
            @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventId);
}
