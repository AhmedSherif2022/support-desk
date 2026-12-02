package com.supportdesk.azure.enums;

import java.util.Locale;
import java.util.Optional;

/** The Azure work item states that move a ticket. Any other state (New, Closed ...) is stored but moves nothing. */
public enum AzureState
{
    ACTIVE,
    ASSIGNED,
    RESOLVED,
    REOPENED;

    public static Optional<AzureState> parse(String azureState)
    {
        if (azureState == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(azureState.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
