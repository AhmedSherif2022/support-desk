package com.supportdesk.common.web;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiError;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * E10-S2: errors that never reach a controller (a URL the firewall refuses, a filter that fails) get the same body as
 * every other error. GlobalExceptionHandler covers the rest.
 */
@RestController
@Hidden
public class ApiErrorController implements ErrorController
{
    @RequestMapping("/error")
    public ResponseEntity<ApiError> error(HttpServletRequest request)
    {
        HttpStatus status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer code
                ? HttpStatus.resolve(code) : HttpStatus.NOT_FOUND;       // opened directly: there is no error to show
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        ErrorCode code = status.is5xxServerError() ? ErrorCode.INTERNAL_ERROR : ErrorCode.REQUEST_ERROR;
        Object path = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(code.name(), code.getMessage(),
                        path == null ? request.getRequestURI() : path.toString()));
    }
}
