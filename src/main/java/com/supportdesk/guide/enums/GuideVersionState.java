package com.supportdesk.guide.enums;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(enumAsRef = true, description = "Where a guide version is in its life.\n"
        + "- DRAFT: being edited; agents never see it\n"
        + "- IN_REVIEW: submitted, waiting for a Reviewer's decision\n"
        + "- SCHEDULED: approved to go live at publish_at; ScheduledPublishJob publishes it when the time comes\n"
        + "- LIVE: the version agents run; one per guide\n"
        + "- RETIRED: was live, replaced by a newer version; kept for the runs pinned to it")
public enum GuideVersionState
{
    DRAFT,
    IN_REVIEW,
    SCHEDULED,
    LIVE,
    RETIRED
}
