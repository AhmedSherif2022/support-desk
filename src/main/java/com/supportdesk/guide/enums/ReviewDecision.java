package com.supportdesk.guide.enums;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * E7 contract: what a Reviewer decides on a version that is IN_REVIEW. Member 4 applies it (S6).
 */
@Schema(enumAsRef = true, description = "A Reviewer's decision on a version that is waiting for review.\n"
        + "- APPROVE_NOW: the version goes live at once; the live version it replaces becomes RETIRED\n"
        + "- APPROVE_SCHEDULED: the version is approved to go live at publishAt (SCHEDULED until the job publishes it)\n"
        + "- SEND_BACK: the version returns to the author as a DRAFT, with a note saying what to change")
public enum ReviewDecision
{
    APPROVE_NOW,
    APPROVE_SCHEDULED,
    SEND_BACK
}
