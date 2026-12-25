package com.supportdesk.common.web;

import org.slf4j.MDC;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * E10-S2: the ID that ties together every log line of one request or one job run. It lives in the logging context
 * (MDC), so each log line carries it without the code that logs having to pass it on.
 */
public final class CorrelationId
{
    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "correlationId";

    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private CorrelationId()
    {
    }

    /** The current request's or job run's ID; null outside of both. */
    public static String current()
    {
        return MDC.get(MDC_KEY);
    }

    public static String create()
    {
        return UUID.randomUUID().toString();
    }

    /**
     * The caller's ID when it is a UUID, else a new one. Nothing else is accepted: the value goes to the logs and to
     * Azure, so it must not be able to carry customer data or forged log lines.
     */
    public static String acceptOrCreate(String fromCaller)
    {
        return fromCaller != null && UUID_FORMAT.matcher(fromCaller).matches() ? fromCaller.toLowerCase() : create();
    }

    /** Runs the action under this ID (null keeps the current one), then puts the previous ID back. */
    public static void runWith(String id, Runnable action)
    {
        String previous = current();
        if (id != null) {
            MDC.put(MDC_KEY, id);
        }
        try {
            action.run();
        } finally {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previous);
            }
        }
    }
}
