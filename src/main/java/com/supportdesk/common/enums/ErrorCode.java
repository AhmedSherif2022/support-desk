package com.supportdesk.common.enums;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode
{

    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Username or password is incorrect."),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "Your account is locked because of too many failed logins."),
    PASSWORD_NOT_HASHED(HttpStatus.BAD_REQUEST, "Send the password as its SHA-256 hash: 64 hex characters."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "Please log in to continue."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "You do not have permission to do this."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Refresh token is not valid. Please log in again."),
    REFRESH_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Refresh token has expired. Please log in again."),


    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Some fields are not valid."),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "The request body could not be read."),
    DATA_CONFLICT(HttpStatus.CONFLICT, "This data conflicts with existing data."),
    REQUEST_ERROR(HttpStatus.BAD_REQUEST, "The request could not be handled."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong. Please try again."),

    // customers
    CUSTOMER_NOT_FOUND(HttpStatus.NOT_FOUND, "This customer does not exist."),
    CALLER_NOT_VERIFIED(HttpStatus.FORBIDDEN, "Verify the caller before doing this."),
    TOO_FEW_CHECKS(HttpStatus.UNPROCESSABLE_ENTITY, "Two checks must pass."),
    TOO_MANY_SEARCHES(HttpStatus.TOO_MANY_REQUESTS, "Too many searches. Wait a few minutes and try again."),
    CUSTOM_RANGE_REQUIRED(HttpStatus.BAD_REQUEST, "A custom range needs from and to, with from before to."),


    TICKET_NOT_FOUND(HttpStatus.NOT_FOUND, "This ticket does not exist."),
    CATEGORY_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY, "This category does not exist."),
    DUPLICATE_OPEN_TICKET(HttpStatus.CONFLICT, "This customer already has an open ticket for this problem."),
    CATEGORY_INACTIVE(HttpStatus.UNPROCESSABLE_ENTITY, "This category is no longer used."),
    SUBCATEGORY_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Choose a sub-category."),
    REFERENCE_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Transaction reference must start with TRX-"),
    REFERENCE_FORMAT(HttpStatus.UNPROCESSABLE_ENTITY, "The transaction reference format is not valid."),
    CATEGORY_CODE_TAKEN(HttpStatus.CONFLICT, "A category or sub-category with this code already exists."),
    NOT_A_TOP_CATEGORY(HttpStatus.UNPROCESSABLE_ENTITY, "Sub-categories can only be added under a top-level category."),
    INVALID_REFERENCE_PATTERN(HttpStatus.UNPROCESSABLE_ENTITY, "The reference pattern is not a valid regular expression."),
    INVALID_STATUS_TRANSITION(HttpStatus.UNPROCESSABLE_ENTITY, "This status change is not allowed."),
    STEP_NOT_YOURS(HttpStatus.UNPROCESSABLE_ENTITY, "This step is taken by someone else: another role, a guide or the system."),
    REASON_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Give a reason for this step."),

    // escalation to SRE (E5)
    ALREADY_ESCALATED(HttpStatus.CONFLICT, "This ticket is already escalated to SRE."),
    ESCALATION_NOT_FOUND(HttpStatus.NOT_FOUND, "This ticket has not been escalated to SRE."),
    SRE_UPDATE_NOT_ALLOWED(HttpStatus.UNPROCESSABLE_ENTITY, "Ask SRE for an update only while the ticket is With SRE and not part of an incident."),
    SRE_UPDATE_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "SRE was asked for an update less than an hour ago."),

    // guides
    GUIDE_NOT_FOUND(HttpStatus.NOT_FOUND, "This guide does not exist or has no live version."),
    GUIDE_RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "This guide run does not exist."),
    GUIDE_RUN_ALREADY_ACTIVE(HttpStatus.CONFLICT, "This ticket already has a guide in progress."),
    GUIDE_RUN_NOT_ACTIVE(HttpStatus.CONFLICT, "This guide run is finished."),
    GUIDE_DOES_NOT_FIT(HttpStatus.UNPROCESSABLE_ENTITY, "This guide does not fit the ticket's platform, category or error."),
    INVALID_GUIDE_ROUTE(HttpStatus.UNPROCESSABLE_ENTITY, "This answer does not fit the current step."),
    GUIDE_OUTCOME_NOT_REACHED(HttpStatus.CONFLICT, "Finish the guide's questions before completing it."),
    GUIDE_RUN_STILL_ACTIVE(HttpStatus.CONFLICT, "Finish the guide before flagging one of its steps."),
    GUIDE_STEP_ALREADY_FLAGGED(HttpStatus.CONFLICT, "You already flagged this step on this run."),
    GUIDE_FEEDBACK_NOT_FOUND(HttpStatus.NOT_FOUND, "This feedback does not exist."),
    GUIDE_STEP_NOT_TAKEN(HttpStatus.UNPROCESSABLE_ENTITY, "Only a step taken during this run, or where an abandoned run stopped, can be flagged."),

    // guides (E7 authoring and review)
    GUIDE_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND, "This guide version does not exist."),
    GUIDE_HAS_PROBLEMS(HttpStatus.UNPROCESSABLE_ENTITY, "Fix the problems in this guide version first."),
    GUIDE_NOT_DRAFT(HttpStatus.CONFLICT, "Only a draft can be saved or submitted for review."),
    GUIDE_NOT_IN_REVIEW(HttpStatus.CONFLICT, "Only a version waiting for review can be approved; a scheduled one can only be sent back."),
    GUIDE_NOT_RETIRED(HttpStatus.CONFLICT, "Only a retired version can be rolled back to."),
    SELF_APPROVAL_BLOCKED(HttpStatus.FORBIDDEN, "You cannot approve a guide you wrote. Another reviewer has to."),
    ERROR_RULE_EXISTS(HttpStatus.CONFLICT, "This error code already has a rule. Edit it instead."),
    ERROR_RULE_NOT_FOUND(HttpStatus.NOT_FOUND, "There is no rule for this error code."),
    REVIEW_NOTE_REQUIRED(HttpStatus.BAD_REQUEST, "Write a note saying what to change when you send a version back."),
    GUIDE_DRAFT_ALREADY_OPEN(HttpStatus.CONFLICT, "This guide already has a version being edited, reviewed or scheduled. Finish that one first."),
    GUIDE_TITLE_TAKEN(HttpStatus.CONFLICT, "A guide with this title already exists."),
    GUIDE_HAS_NO_LIVE_VERSION(HttpStatus.UNPROCESSABLE_ENTITY, "This guide has no live version to copy into a draft."),

    // incidents
    INCIDENT_NOT_FOUND(HttpStatus.NOT_FOUND, "This incident does not exist."),
    INCIDENT_ALREADY_OPEN(HttpStatus.CONFLICT, "An incident for this error code and platform is already open."),
    INCIDENT_NOT_OPEN(HttpStatus.UNPROCESSABLE_ENTITY, "Tickets can join only an OPEN incident."),
    INCIDENT_ALREADY_RESOLVED(HttpStatus.CONFLICT, "This incident is already resolved."),
    TICKET_IN_OTHER_INCIDENT(HttpStatus.CONFLICT, "This ticket is already part of an incident."),
    TICKET_NOT_OPEN(HttpStatus.UNPROCESSABLE_ENTITY, "A resolved or closed ticket cannot join an incident."),
    INCIDENT_CODE_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Give the category or the error code of the outage."),
    UNKNOWN_INCIDENT_CODE(HttpStatus.UNPROCESSABLE_ENTITY, "No error rule or category uses this error code."),
    INCIDENT_CODE_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY, "This error code does not belong to the chosen category."),
    INVALID_SETTING_VALUE(HttpStatus.UNPROCESSABLE_ENTITY, "This setting value is not allowed.");

    private final HttpStatus status;
    private final String message;
}
