package com.supportdesk.common.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;

/**
 * E10-S2: gives every request a correlation ID, returns it in the X-Correlation-ID header, and logs one line per
 * request. It runs before the security filters, so a 401 or 403 has an ID too.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter
{
    private static final String ATTRIBUTE = CorrelationIdFilter.class.getName() + ".id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException
    {
        // An error or async dispatch is still the same request: keep its ID.
        String id = (String) request.getAttribute(ATTRIBUTE);
        if (id == null) {
            id = CorrelationId.acceptOrCreate(request.getHeader(CorrelationId.HEADER));
            request.setAttribute(ATTRIBUTE, id);
            response.setHeader(CorrelationId.HEADER, id);
        }

        long start = System.nanoTime();
        MDC.put(CorrelationId.MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            if (request.getDispatcherType() == DispatcherType.REQUEST) {
                logRequest(request, response, (System.nanoTime() - start) / 1_000_000);
            }
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    /** The route (/api/customers/{cif}), never the real path or query: those can hold a CIF or a mobile number. */
    private static void logRequest(HttpServletRequest request, HttpServletResponse response, long millis)
    {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = pattern == null ? "-" : pattern.toString();
        log.atInfo()
                .addKeyValue("method", request.getMethod())       // separate fields in the JSON logs
                .addKeyValue("route", route)
                .addKeyValue("status", response.getStatus())
                .addKeyValue("durationMs", millis)
                .log("Request handled: {} {} {} in {} ms", request.getMethod(), route, response.getStatus(), millis);
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch()
    {
        return false;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch()
    {
        return false;
    }
}
