package com.supportdesk.audit.enums;
import io.swagger.v3.oas.annotations.media.Schema;

// Adding a value also needs the ck_audit_logs_action constraint widened in a migration.
@Schema(enumAsRef = true, description = "What an audit record is about.\n"
        + "- ACCESS_DENIED: a request was refused for the user's role (403)\n"
        + "- USER_LOGIN, USER_LOCKED: a login, and an account locked after failed logins\n"
        + "- CUSTOMER_SEARCHED, CUSTOMER_DATA_VIEWED: a customer search, and a Customer 360 opened\n"
        + "- CALLER_VERIFIED, CALLER_VERIFICATION_FAILED: the caller's identity checks passed or failed\n"
        + "- CUSTOMER_FIELD_REVEALED: one masked field (national ID or mobile) was shown\n"
        + "- TICKET_CREATED, TICKET_STATUS_CHANGED: a ticket was created, or took a step (the record names the step)\n"
        + "- TICKET_TRANSITION_REJECTED: a step was refused because it does not start from the ticket's status\n"
        + "- CUSTOMER_CONTACTED: what the customer was told was logged\n"
        + "- SLA_WARNING, SLA_BREACHED: a ticket's SLA became at risk, or breached\n"
        + "- GUIDE_STARTED, GUIDE_COMPLETED: a troubleshooting guide was started or finished on a ticket\n"
        + "- GUIDE_STEP_FLAGGED: an agent reported a step of a finished run as wrong or unclear\n"
        + "- GUIDE_FEEDBACK_RESOLVED: the Guide Admin marked a flagged step done\n"
        + "- MONITOR_JOB_RUN: the monitor job ran (rows read, tickets created, duplicates, grouped, unknown codes)\n"
        + "- ERROR_EVENT_JOINED: a detected error joined a customer's open ticket instead of making a new one\n"
        + "- INCIDENT_CREATED: enough different customers hit the same error on the same platform, so their tickets "
        + "were grouped into one incident and set to CRITICAL\n"
        + "- INCIDENT_TICKETS_LINKED: later tickets of the same error and platform joined an existing incident\n"
        + "- INCIDENT_RESOLVED: an agent marked an incident resolved; its Service health row is no longer DOWN\n"
        + "- SETTING_CHANGED: the Guide Admin changed a runtime setting (the record holds the old and new value)\n"
        + "- CATEGORY_CREATED: the Guide Admin added a ticket category or sub-category\n"
        + "- TICKET_ESCALATED: an agent escalated a ticket to SRE (reason and urgency; the work item is sent by the outbox)\n"
        + "- AZURE_SYNC_FAILED: a call to Azure DevOps failed the maximum number of times; the failed-integration alert fired\n"
        + "- AZURE_WEBHOOK_RECEIVED: an Azure DevOps change (webhook or reconciliation) was applied to a ticket or incident\n"
        + "- SRE_UPDATE_REQUESTED: an agent asked SRE for an update (a comment went to the work item)\n"
        + "- FIX_CONFIRMED: the customer confirmed the SRE fix (the ticket resolved)\n"
        + "- FIX_REJECTED: the customer said the fix did not work (reopen comment to the work item when there is one; the ticket waits Reopened until SRE reopens it)\n"
        + "- GUIDE_DRAFT_CREATED: a Guide Admin started a guide, or copied a version into a new draft\n"
        + "- GUIDE_SUBMITTED: a draft went to a Reviewer, with the author's reason\n"
        + "- GUIDE_SENT_BACK: a Reviewer returned a version to its author with a note\n"
        + "- GUIDE_SELF_APPROVAL_BLOCKED: the author tried to approve their own version; refused and recorded\n"
        + "- GUIDE_SCHEDULED: a Reviewer approved the version to go live at a chosen time\n"
        + "- GUIDE_PUBLISHED: the version became live; the version it replaced was retired\n"
        + "- GUIDE_ROLLED_BACK: a retired version was copied into a new draft to go through review again\n"
        + "- ERROR_RULE_CREATED: the Guide Admin mapped an error code to a rule; its open triage tickets moved to the agent queue\n"
        + "- ERROR_RULE_UPDATED: an error rule was edited, deactivated or turned back on")
public enum AuditAction {
    ACCESS_DENIED,
    USER_LOGIN,
    USER_LOCKED,
    CUSTOMER_DATA_VIEWED,
    CUSTOMER_SEARCHED,
    CALLER_VERIFIED,
    CALLER_VERIFICATION_FAILED,
    CUSTOMER_FIELD_REVEALED,
    TICKET_CREATED,
    TICKET_STATUS_CHANGED,
    TICKET_TRANSITION_REJECTED,
    CUSTOMER_CONTACTED,
    SLA_WARNING,
    SLA_BREACHED,
    GUIDE_STARTED,
    GUIDE_COMPLETED,
    GUIDE_STEP_FLAGGED,
    GUIDE_FEEDBACK_RESOLVED,
    MONITOR_JOB_RUN,
    ERROR_EVENT_JOINED,
    INCIDENT_CREATED,
    INCIDENT_TICKETS_LINKED,
    INCIDENT_RESOLVED,
    SETTING_CHANGED,
    CATEGORY_CREATED,
    TICKET_ESCALATED,
    AZURE_SYNC_FAILED,
    AZURE_WEBHOOK_RECEIVED,
    SRE_UPDATE_REQUESTED,
    FIX_CONFIRMED,
    FIX_REJECTED,
    GUIDE_DRAFT_CREATED,
    GUIDE_SUBMITTED,
    GUIDE_SENT_BACK,
    GUIDE_SELF_APPROVAL_BLOCKED,
    GUIDE_SCHEDULED,
    GUIDE_PUBLISHED,
    GUIDE_ROLLED_BACK,
    ERROR_RULE_CREATED,
    ERROR_RULE_UPDATED
}

