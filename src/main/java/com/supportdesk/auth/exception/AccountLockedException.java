package com.supportdesk.auth.exception;
import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.RetryLaterException;

import java.time.Duration;
import java.time.Instant;


/** 423 ACCOUNT_LOCKED: retryAt is the end of the lock, served by the shared RetryLaterException handler. */
public class AccountLockedException extends RetryLaterException
{
    public AccountLockedException(Instant lockedUntil, Duration remaining)
    {
        super(ErrorCode.ACCOUNT_LOCKED, ErrorCode.ACCOUNT_LOCKED.getMessage() + " Try again in " + minutes(remaining) + ".",
                lockedUntil, (remaining.toMillis() + 999) / 1000);   // round up: never say 0 while still locked
    }

    private static String minutes(Duration remaining)
    {
        long minutes = Math.max(1, (remaining.toSeconds() + 59) / 60);
        return minutes == 1 ? "1 minute" : minutes + " minutes";
    }

}
