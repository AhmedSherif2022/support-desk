package com.supportdesk.common.exception;

import com.supportdesk.common.enums.ErrorCode;
import lombok.Getter;

import java.util.List;

/** An ApiException that also lists what is wrong, sent back as ApiError.problems (E7: GUIDE_HAS_PROBLEMS). */
@Getter
public class ProblemsException extends ApiException
{
    private final List<?> problems;

    public ProblemsException(ErrorCode errorCode, String message, List<?> problems)
    {
        super(errorCode, message);
        this.problems = List.copyOf(problems);
    }
}
