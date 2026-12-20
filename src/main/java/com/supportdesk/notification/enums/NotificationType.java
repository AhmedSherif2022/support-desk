package com.supportdesk.notification.enums;

import io.swagger.v3.oas.annotations.media.Schema;

/** A new type also needs the ck_notifications_type check widened (V32). */
@Schema(enumAsRef = true, description = "What happened.\n"
        + "- `WORK_ITEM_CREATED`: the ticket's Azure DevOps work item was created.\n"
        + "- `SRE_RESOLVED`: SRE resolved the work item; call the customer to confirm.\n"
        + "- `SLA_WARNING`: the ticket is close to its SLA target.\n"
        + "- `SLA_BREACHED`: the ticket is past its SLA target.\n"
        + "- `INCIDENT_STARTED`: a known incident started.\n"
        + "- `GUIDE_UPDATED`: a new version of a guide went live.\n"
        + "- `SRE_UPDATE_REQUESTED`: an agent asked SRE for an update (Team Leader).\n"
        + "- `SEARCH_RATE_LIMITED`: an agent reached the customer search limit (Team Leader).")
public enum NotificationType
{
    WORK_ITEM_CREATED,
    SRE_RESOLVED,
    SLA_WARNING,
    SLA_BREACHED,
    INCIDENT_STARTED,
    GUIDE_UPDATED,
    SRE_UPDATE_REQUESTED,
    SEARCH_RATE_LIMITED
}
