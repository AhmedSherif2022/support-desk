package com.supportdesk.guide.exception;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.ApiException;

/**
 * E7-S6: the Reviewer wrote the version they tried to approve. Thrown after GUIDE_SELF_APPROVAL_BLOCKED is audited;
 * the decision commits on this exception (noRollbackFor), so the audit row survives the 403.
 */
public class SelfApprovalBlockedException extends ApiException
{
    public SelfApprovalBlockedException(Long guideId, int versionNumber)
    {
        super(ErrorCode.SELF_APPROVAL_BLOCKED, "You wrote version " + versionNumber + " of guide " + guideId
                + ". Another reviewer has to approve it.");
    }
}
