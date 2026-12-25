package com.supportdesk.common.exception;
import com.supportdesk.auth.exception.InvalidCredentialsException;
import com.supportdesk.common.enums.ErrorCode;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mapping.PropertyReferenceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;


@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler
{

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException ex, HttpServletRequest request) {
        return ResponseEntity
                .status(ex.getStatus())
                .body(ApiError.of(ex.getCode(), ex.getMessage(), request.getRequestURI()));
    }


    // GUIDE_HAS_PROBLEMS: the editor shows each problem next to its step.
    @ExceptionHandler(ProblemsException.class)
    public ResponseEntity<ApiError> handleProblems(ProblemsException ex, HttpServletRequest request) {
        return ResponseEntity
                .status(ex.getStatus())
                .body(ApiError.withProblems(ex.getCode(), ex.getMessage(), request.getRequestURI(), ex.getProblems()));
    }


    // 423 with retryAt / retryAfterSeconds (and Retry-After) so the login screen can show a countdown.
    // Any refusal that clears at a known time (423 ACCOUNT_LOCKED, 429 SRE_UPDATE_TOO_SOON): retryAt /
    // retryAfterSeconds + Retry-After.
    @ExceptionHandler(RetryLaterException.class)
    public ResponseEntity<ApiError> handleRetryLater(RetryLaterException ex, HttpServletRequest request) {
        return ResponseEntity
                .status(ex.getStatus())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(ApiError.retryLater(ex.getCode(), ex.getMessage(), request.getRequestURI(),
                        ex.getRetryAt(), ex.getRetryAfterSeconds()));
    }


    // 401 from login with attemptsLeft, so the login screen can warn before the lock.
    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ApiError> handleInvalidCredentials(InvalidCredentialsException ex, HttpServletRequest request) {
        return ResponseEntity
                .status(ex.getStatus())
                .body(ApiError.withAttemptsLeft(ex.getCode(), ex.getMessage(), request.getRequestURI(), ex.getAttemptsLeft()));
    }


    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        ErrorCode code = ErrorCode.VALIDATION_FAILED;
        return ResponseEntity
                .status(code.getStatus())
                .body(ApiError.withFields(code.name(), code.getMessage(), fieldErrors, request.getRequestURI()));
    }


    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        throw ex;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        return error(ErrorCode.MALFORMED_REQUEST, request);
    }

    // An unknown sort field, e.g. GET /api/tickets?sort=bogus.
    @ExceptionHandler(PropertyReferenceException.class)
    public ResponseEntity<ApiError> handleUnknownProperty(PropertyReferenceException ex, HttpServletRequest request) {
        return error(ErrorCode.REQUEST_ERROR, request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        return error(ErrorCode.REQUEST_ERROR, request);
    }

    // A unique or foreign-key constraint hit in the database, e.g. a duplicate username, email or mobile number.
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataConflict(DataIntegrityViolationException ex, HttpServletRequest request) {
        log.warn("Data conflict on {}: {}", request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return error(ErrorCode.DATA_CONFLICT, request);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleConcurrentChange(OptimisticLockingFailureException ex, HttpServletRequest request) {
        log.warn("Concurrent change on {}: {}", request.getRequestURI(), ex.getMessage());
        return error(ErrorCode.DATA_CONFLICT, request);
    }


    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        // The user closed a screen that held a live stream (E9-S2): nobody is left to answer, and nothing went wrong.
        if (ex instanceof IOException && request.getDispatcherType() == DispatcherType.ASYNC) {
            return null;
        }
        // Spring's own web errors (wrong HTTP method, unknown URL...) already know their status.
        if (ex instanceof ErrorResponse errorResponse) {
            return ResponseEntity
                    .status(errorResponse.getStatusCode())
                    .body(ApiError.of(ErrorCode.REQUEST_ERROR.name(), ErrorCode.REQUEST_ERROR.getMessage(),
                            request.getRequestURI()));
        }
        log.error("Unexpected error on {}", request.getRequestURI(), ex);
        return error(ErrorCode.INTERNAL_ERROR, request);
    }

    private static ResponseEntity<ApiError> error(ErrorCode code, HttpServletRequest request) {
        return ResponseEntity
                .status(code.getStatus())
                .contentType(MediaType.APPLICATION_JSON)   // also to a client that only asked for an event stream
                .body(ApiError.of(code.name(), code.getMessage(), request.getRequestURI()));
    }
}
