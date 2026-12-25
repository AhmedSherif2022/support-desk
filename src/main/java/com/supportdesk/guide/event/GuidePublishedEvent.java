package com.supportdesk.guide.event;

import java.time.Instant;

/** E7-S7: a guide version went live. Sent to agents' screens after the publish commits (NotificationStreamService). */
public record GuidePublishedEvent(Long guideId, String title, int versionNumber, Instant publishedAt)
{
}
