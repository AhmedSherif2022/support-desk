package com.supportdesk.guide.entity;

import com.supportdesk.customer.enums.Platform;

import java.util.Set;

/**
 * E7-S2: a draft's own match rules (guide_versions.match_rules). The editor changes these, never the live guide's, so
 * agents keep getting the live guide exactly as it is until the draft is published (Member 4 copies them to the guide).
 */
public record GuideMatchRules(String categoryCode, Set<Platform> platforms, Set<String> errorCodes)
{
    public GuideMatchRules
    {
        platforms = platforms == null ? Set.of() : Set.copyOf(platforms);
        errorCodes = errorCodes == null ? Set.of() : Set.copyOf(errorCodes);
    }

    /** The rules agents are matched by today: the guide's own columns. */
    public static GuideMatchRules of(Guide guide)
    {
        return new GuideMatchRules(guide.getCategory().getCode(), Set.copyOf(guide.getPlatforms()),
                Set.copyOf(guide.getErrorCodes()));
    }
}
