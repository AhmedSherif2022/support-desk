package com.supportdesk.azure.dto;

import com.supportdesk.azure.enums.EscalationUrgency;
import com.supportdesk.azure.enums.SyncStatus;
import com.supportdesk.ticket.enums.TicketStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** E5-S5 and E5-S6 (Member 3): the read-only SRE panel and asking SRE for an update. */
public final class SreDtos
{
    private SreDtos()
    {
    }

    /** E5-S5: everything SRE-side the agent may tell the customer. Nothing here changes Azure. */
    public record SrePanelDto(
            @Schema(example = "#2001") String ticketNumber,
            @Schema(example = "WITH_SRE") TicketStatus ticketStatus,
            @Schema(description = "Azure DevOps work item number, shown as plain text (no link); null until Azure "
                    + "confirms.", example = "70001", types = {"integer", "null"}) Long workItemNumber,
            @Schema(example = "SYNCED") SyncStatus syncStatus,
            @Schema(description = "Text for the sync chip.", example = "synced") String syncLabel,
            @Schema(description = "Azure revision of the work item last applied.", example = "4",
                    types = {"integer", "null"}) Integer revision,
            @Schema(description = "SRE state in Azure DevOps, e.g. New, Active, Resolved.", example = "Active",
                    types = {"string", "null"}) String sreState,
            @Schema(description = "The incident the ticket follows (grouped or escalated into it); null when none.",
                    example = "7", types = {"integer", "null"}) Long incidentId,
            @Schema(description = "SRE engineer who owns the work item.", example = "Karim Adel",
                    types = {"string", "null"}) String owner,
            @Schema(description = "Latest comment SRE tagged public; other comments never reach the portal.",
                    example = "Fix deployed to staging, rolling out at 14:00.", types = {"string", "null"})
            String latestPublicUpdate,
            @Schema(example = "Transfer debited but not credited; guide reached escalate.") String escalationReason,
            @Schema(example = "HIGH") EscalationUrgency urgency,
            @Schema(description = "Root cause summary SRE gave when resolving.", types = {"string", "null"})
            String rcaSummary,
            @Schema(description = "When the agent last asked SRE for an update.", types = {"string", "null"})
            Instant lastUpdateRequestedAt,
            @Schema(description = "True when Ask SRE for update is offered: With SRE, not part of an incident, and "
                    + "not asked in the last hour.") boolean canAskForUpdate,
            @Schema(description = "When asking is blocked by the one-hour limit: the time it opens again.",
                    types = {"string", "null"}) Instant askAgainAt,
            @Schema(description = "True when the ticket waits for the agent to call and confirm the fix (In Review): "
                    + "POST /api/review/tickets/{number}/steps with REVIEWER_APPROVES (confirmed) or "
                    + "REVIEWER_REJECTS and a reason (still not working).") boolean canConfirmFix)
    {
    }

    /** E5-S6: the optional note goes into the comment SRE receives, without customer data. */
    public record SreUpdateRequest(
            @Schema(description = "Optional, added to the comment SRE receives. Customer data is removed first.",
                    example = "Customer calls again; branch visit planned tomorrow.", types = {"string", "null"})
            @Size(max = 500, message = "The note can be at most 500 characters.") String note)
    {
    }
}
