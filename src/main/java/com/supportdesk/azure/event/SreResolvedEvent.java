package com.supportdesk.azure.event;

/** E5-S4: Azure says Resolved. The ticket is now In Review. E9 will send "SRE fixed it, confirm" to the agent. */
public record SreResolvedEvent(Long ticketNumber, long workItemId, String rcaSummary)
{
}
