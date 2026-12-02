package com.supportdesk.azure.dto;

/**
 * E5-S4: one change in Azure DevOps, in our own words. Built from a webhook or from the reconciliation job.
 * A null field means "this event did not carry it".
 *
 * @param publicComment text of a comment tagged public; comments that are not public never get here
 */
public record AzureWorkItemEvent(long workItemId, int revision, String state, String owner, String publicComment,
                                 String rcaSummary)
{
}
