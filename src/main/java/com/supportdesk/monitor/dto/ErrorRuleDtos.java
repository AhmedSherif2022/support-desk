package com.supportdesk.monitor.dto;

import com.supportdesk.ticket.enums.TicketPriority;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** E8-S1 "Map to a rule" and E8-S4 rules list: how an error code becomes a ticket. */
public final class ErrorRuleDtos
{
    private ErrorRuleDtos()
    {
    }

    @Schema(description = "Map an error code to a rule. Every open triage ticket with that code takes these values and "
            + "moves to the agent queue, in the same transaction.")
    public record CreateErrorRuleRequest(
            @Schema(example = "ERR_NEW_777", description = "Letters, digits and _ ; stored in upper case.")
            @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9_]+") String errorCode,
            @Schema(example = "PAYMENT_FAILED", description = "An active sub-category code.")
            @NotBlank String categoryCode,
            @Schema(example = "Card token expired at checkout", description = "Becomes the ticket title.")
            @NotBlank @Size(max = 150) String issue,
            @Schema(example = "HIGH") @NotNull TicketPriority priority,
            @Schema(description = "Escalate new tickets from this code to SRE straight away.", example = "false")
            boolean autoEscalate)
    {
    }

    @Schema(description = "Edit a rule. active = false stops new tickets from it: later errors with the code go to "
            + "Triage again. Turning it back on moves the code's open triage tickets to the queue.")
    public record UpdateErrorRuleRequest(
            @Schema(example = "PAYMENT_FAILED") @NotBlank String categoryCode,
            @Schema(example = "Card token expired at checkout") @NotBlank @Size(max = 150) String issue,
            @Schema(example = "HIGH") @NotNull TicketPriority priority,
            @Schema(example = "false") boolean autoEscalate,
            @Schema(example = "true") boolean active)
    {
    }

    public record ErrorRuleDto(
            @Schema(example = "ERR_NEW_777") String errorCode,
            @Schema(example = "PAYMENT_FAILED") String categoryCode,
            @Schema(example = "Payments / Payment failed") String categoryName,
            @Schema(example = "Card token expired at checkout") String issue,
            @Schema(example = "HIGH") TicketPriority priority,
            @Schema(example = "false") boolean autoEscalate,
            @Schema(example = "true") boolean active,
            @Schema(description = "Error rows with this code in the last 7 days.", example = "12") long eventsLast7Days,
            @Schema(description = "Open tickets with this code (any origin).", example = "3") long openTickets,
            Instant createdAt,
            Instant updatedAt)
    {
    }

    @Schema(description = "The saved rule and the triage tickets it moved to the agent queue.")
    public record RuleSavedDto(
            ErrorRuleDto rule,
            @Schema(example = "3") int movedTickets,
            @Schema(example = "[\"#2107\", \"#2108\", \"#2110\"]") List<String> movedTicketNumbers)
    {
    }
}
