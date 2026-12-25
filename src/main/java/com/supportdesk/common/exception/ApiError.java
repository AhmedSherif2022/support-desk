package com.supportdesk.common.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.supportdesk.common.web.CorrelationId;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ApiError
        (
        @Schema(description = "What went wrong, as a stable code to handle in code.", example = "TICKET_NOT_FOUND") String code,
        @Schema(description = "What went wrong, in words to show the user.", example = "This ticket does not exist.") String message,
        @Schema(description = "For VALIDATION_FAILED: one message per invalid field. Empty otherwise.", example = "{\"priority\": \"Choose the priority.\"}") Map<String, String> fieldErrors,
        @Schema(description = "The request path.", example = "/api/tickets/2001") String path,
        @Schema(description = "When the error happened.", example = "2026-11-16T10:00:00Z") Instant timestamp,

        @Schema(description = "Only when the request can be retried later (ACCOUNT_LOCKED, SRE_UPDATE_TOO_SOON): the earliest retry time.",
                example = "2026-11-12T10:15:00Z", nullable = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant retryAt,

        @Schema(description = "Only with retryAt: seconds left until then, for a countdown. Also sent as the Retry-After header.",
                example = "900", nullable = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Long retryAfterSeconds,

        @Schema(description = "Only on INVALID_CREDENTIALS from login: wrong passwords left before the account locks.",
                example = "3", nullable = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer attemptsLeft,

        @Schema(description = "Only on GUIDE_HAS_PROBLEMS: what is wrong with the guide tree, one entry per problem (type, stepKey, message).",
                nullable = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<?> problems,

        @Schema(description = "The request's ID, also in the X-Correlation-ID header. Quote it when reporting a problem: "
                + "every log line of the request carries it.",
                example = "7b0c2f6e-3a53-4f0e-9d3f-0f5b8c1f2a11", nullable = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String correlationId
)
{

    public static ApiError of(String code, String message, String path)
    {
        return new ApiError(code, message, Map.of(), path, Instant.now(), null, null, null, null, CorrelationId.current());
    }

    public static ApiError withFields(String code, String message, Map<String, String> fieldErrors, String path)
    {
        return new ApiError(code, message, fieldErrors, path, Instant.now(), null, null, null, null, CorrelationId.current());
    }

    public static ApiError retryLater(String code, String message, String path, Instant retryAt, long retryAfterSeconds)
    {
        return new ApiError(code, message, Map.of(), path, Instant.now(), retryAt, retryAfterSeconds, null, null, CorrelationId.current());
    }

    public static ApiError withAttemptsLeft(String code, String message, String path, int attemptsLeft)
    {
        return new ApiError(code, message, Map.of(), path, Instant.now(), null, null, attemptsLeft, null, CorrelationId.current());
    }

    public static ApiError withProblems(String code, String message, String path, List<?> problems)
    {
        return new ApiError(code, message, Map.of(), path, Instant.now(), null, null, null, List.copyOf(problems),
                CorrelationId.current());
    }
}
