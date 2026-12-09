package com.supportdesk.incident.dto;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.entity.IncidentTicket;
import com.supportdesk.incident.enums.IncidentSource;
import com.supportdesk.incident.enums.IncidentStatus;
import com.supportdesk.ticket.entity.Ticket;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class IncidentDtos
{
    private IncidentDtos()
    {
    }

    /** One grouped outage as the Agent sees it. No customer data: the tickets endpoint lists who was hit. */
    public record IncidentDto(
            @Schema(example = "7") Long id,
            @Schema(example = "ERR_AUTH_503") String errorCode,
            @Schema(example = "MOBILE") Platform platform,
            @Schema(example = "AUTH") String service,
            @Schema(example = "OPEN") IncidentStatus status,
            @Schema(description = "Different customers behind the linked tickets.", example = "5") int affectedCustomerCount,
            @Schema(description = "Tickets linked to this incident.", example = "5") long ticketCount,
            @Schema(example = "2026-11-22T10:20:00Z") Instant firstOccurredAt,
            @Schema(example = "2026-11-22T10:31:00Z") Instant lastOccurredAt,
            @Schema(example = "2026-11-22T10:32:00Z") Instant createdAt,
            @Schema(example = "2026-11-22T10:32:00Z") Instant updatedAt,
            @Schema(types = {"string", "null"}) Instant resolvedAt,
            @Schema(example = "MANUAL") IncidentSource source,
            @Schema(description = "Set on manual incidents.", types = {"string", "null"},
                    example = "Mobile login down for many customers") String title,
            @Schema(description = "Set on manual incidents when given.", types = {"string", "null"},
                    example = "Several callers since 10:00 say the app shows 'service unavailable' at login.")
            String description,
            @Schema(description = "Username of the agent who opened a manual incident.", types = {"string", "null"},
                    example = "mona.hassan") String createdBy)
    {
        public static IncidentDto from(Incident incident, long ticketCount)
        {
            return new IncidentDto(incident.getId(), incident.getErrorCode(), incident.getPlatform(),
                    incident.getService(), incident.getStatus(), incident.getAffectedCustomerCount(), ticketCount,
                    incident.getFirstOccurredAt(), incident.getLastOccurredAt(), incident.getCreatedAt(),
                    incident.getUpdatedAt(), incident.getResolvedAt(), incident.getSource(), incident.getTitle(),
                    incident.getDescription(),
                    incident.getCreatedBy() == null ? null : incident.getCreatedBy().getUsername());
        }
    }

    /** An agent opens an incident by hand. */
    public record CreateIncidentRequest(
            @Schema(description = "Short name of the outage.", example = "Mobile login down for many customers")
            @NotBlank(message = "Give the incident a title.")
            @Size(max = 150, message = "The title must be at most 150 characters.")
            String title,
            @Schema(description = "What is happening, in a few lines.",
                    example = "Several callers since 10:00 say the app shows 'service unavailable' at login.")
            @Size(max = 1000, message = "The description must be at most 1000 characters.")
            String description,
            @Schema(description = "The ticket category customers call about (recommended). The incident's error code "
                    + "comes from it, so new tickets in this category join the incident.", types = {"string", "null"},
                    example = "LOGIN_FAILED")
            @Size(max = 50, message = "The category code must be at most 50 characters.")
            String categoryCode,
            @Schema(description = "The error code customers hit. Give this or categoryCode. It must be a known code: "
                    + "an error rule, a category's default error code, or a category code.", types = {"string", "null"},
                    example = "ERR_AUTH_503")
            @Pattern(regexp = "^[A-Za-z0-9_]{2,40}$",
                    message = "The error code must be 2 to 40 letters, digits or _.")
            String errorCode,
            @Schema(example = "MOBILE")
            @NotNull(message = "Choose the platform: MOBILE, WEB or BRANCH.")
            Platform platform,
            @Schema(description = "The bank service that is failing. Leave empty to take it from the category.",
                    types = {"string", "null"}, example = "AUTH")
            @Pattern(regexp = "^[A-Za-z0-9_]{2,40}$", message = "The service must be 2 to 40 letters, digits or _.")
            String service,
            @Schema(description = "When the outage started. Leave empty for now.", types = {"string", "null"},
                    example = "2026-12-09T10:00:00Z")
            @PastOrPresent(message = "The start time cannot be in the future.")
            Instant startedAt,
            @Schema(description = "Open tickets to link right away (optional, up to 100).", example = "[2104, 2105]")
            @Size(max = 100, message = "Link at most 100 tickets at once.")
            List<@NotNull @Positive Long> ticketNumbers)
    {
    }

    /** An agent closes the outage. The note is kept in the audit record. */
    public record ResolveIncidentRequest(
            @Schema(description = "What fixed it (optional).", types = {"string", "null"},
                    example = "SMS provider restored; OTPs are arriving again.")
            @Size(max = 1000, message = "The note must be at most 1000 characters.")
            String note)
    {
    }

    /** Tickets to add to an OPEN incident (manual or automatic). */
    public record LinkTicketsRequest(
            @Schema(example = "[2106, 2107]")
            @NotEmpty(message = "Give at least one ticket number.")
            @Size(max = 100, message = "Link at most 100 tickets at once.")
            List<@NotNull @Positive Long> ticketNumbers)
    {
    }

    /** A ticket inside an incident. The customer is named by CIF and name only; masked fields stay in Customer 360. */
    public record IncidentTicketDto(
            @Schema(example = "2104") Long ticketNumber,
            @Schema(example = "Login failed (auth service unavailable)") String title,
            @Schema(example = "NEW") TicketStatus status,
            @Schema(example = "CRITICAL") TicketPriority priority,
            @Schema(example = "CIF-100249") String customerCif,
            @Schema(example = "Laila Hany") String customerName,
            @Schema(example = "LOGIN_FAILED") String categoryCode,
            @Schema(example = "2026-11-22T10:21:00Z") Instant createdAt,
            @Schema(example = "2026-11-22T10:32:00Z") Instant linkedAt)
    {
        public static IncidentTicketDto from(IncidentTicket link)
        {
            Ticket ticket = link.getTicket();
            return new IncidentTicketDto(ticket.getTicketNumber(), ticket.getTitle(), ticket.getStatus(),
                    ticket.getPriority(), ticket.getCustomer().getCif(), ticket.getCustomer().getFullName(),
                    ticket.getCategory().getCode(), ticket.getCreatedAt(), link.getLinkedAt());
        }
    }

    /** The grouping thresholds in force. */
    public record IncidentSettingsDto(
            @Schema(description = "Different customers needed before one incident is opened.", example = "5")
            int minAffectedCustomers,
            @Schema(description = "Their errors must fall within this many minutes of each other.", example = "15")
            int groupingWindowMinutes)
    {
    }

    public record UpdateIncidentSettingsRequest(
            @Schema(description = "Different customers needed before one incident is opened.", example = "5")
            @NotNull(message = "Give the minimum number of affected customers.")
            @Positive(message = "The minimum number of affected customers must be at least 1.")
            @Max(value = 10_000, message = "The minimum number of affected customers must be at most 10000.")
            Integer minAffectedCustomers,
            @Schema(description = "Grouping window in minutes.", example = "15")
            @NotNull(message = "Give the grouping window in minutes.")
            @Positive(message = "The grouping window must be at least 1 minute.")
            @Max(value = 1_440, message = "The grouping window must be at most 1440 minutes (one day).")
            Integer groupingWindowMinutes)
    {
    }
}
