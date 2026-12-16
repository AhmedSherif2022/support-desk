package com.supportdesk.monitor.dto;

import com.supportdesk.customer.enums.Platform;
import com.supportdesk.ticket.enums.TicketStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** E8-S1: the Guide Admin's Triage screen: open tickets from error codes that have no rule yet. */
public final class TriageDtos
{
    private TriageDtos()
    {
    }

    @Schema(description = "Open triage tickets, one group per unknown error code, the code with the most tickets first.")
    public record TriageResponse(
            @Schema(description = "Open tickets waiting in Triage, all codes together.", example = "4") int ticketCount,
            List<TriageGroupDto> groups)
    {
    }

    @Schema(description = "One unknown error code and the open tickets it opened. Map it to a rule to move them all to "
            + "the agent queue.")
    public record TriageGroupDto(
            @Schema(example = "ERR_NEW_777") String errorCode,
            @Schema(example = "3") int ticketCount,
            @Schema(description = "Different customers among the tickets.", example = "3") int customerCount,
            @Schema(description = "Error rows that opened or joined these tickets.", example = "5") int eventCount,
            @Schema(example = "[\"MOBILE\"]") Set<Platform> platforms,
            @Schema(description = "When the first of those errors occurred.") Instant firstSeen,
            @Schema(description = "When the latest of those errors occurred.") Instant lastSeen,
            @Schema(description = "The latest error's message, to help name the rule.", example = "Card token expired",
                    types = {"string", "null"}) String sampleMessage,
            @Schema(description = "The services the errors came from.", example = "[\"PAYMENTS\"]") Set<String> services,
            List<TriageTicketDto> tickets)
    {
    }

    public record TriageTicketDto(
            @Schema(example = "#2107") String ticketNumber,
            @Schema(example = "CIF100234") String customerCif,
            @Schema(example = "Mona Hassan") String customerName,
            @Schema(example = "MOBILE") Platform platform,
            @Schema(example = "NEW") TicketStatus status,
            Instant createdAt)
    {
    }
}
