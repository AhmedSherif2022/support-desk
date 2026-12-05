package com.supportdesk.common.exception;

import com.supportdesk.common.enums.ErrorCode;
import lombok.Getter;

import java.time.Instant;

/** A refusal that clears at a known time: the answer carries retryAt, retryAfterSeconds and a Retry-After header. */
@Getter
public class RetryLaterException extends ApiException
{
    private final Instant retryAt;
    private final long retryAfterSeconds;

    public RetryLaterException(ErrorCode errorCode, String message, Instant retryAt, long retryAfterSeconds)
    {
        super(errorCode, message);
        this.retryAt = retryAt;
        this.retryAfterSeconds = retryAfterSeconds;
    }
}
