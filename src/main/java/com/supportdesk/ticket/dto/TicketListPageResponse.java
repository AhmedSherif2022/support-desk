package com.supportdesk.ticket.dto;

import com.supportdesk.ticket.dto.TicketWorkspaceDtos.TicketListRow;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.List;
import java.util.Map;

@Schema(description = "Paginated list of the agent's tickets, with chip counts.")
public record TicketListPageResponse(
        @Schema(description = "Items on this page.") List<TicketListRow> items,
        @Schema(description = "Page number, counting from 0.", example = "0") int page,
        @Schema(description = "Requested page size.", example = "8") int size,
        @Schema(description = "Total number of items across all pages.", example = "42") long totalItems,
        @Schema(description = "Total number of pages.", example = "6") int totalPages,
        @Schema(description = "True on the first page.", example = "true") boolean first,
        @Schema(description = "True on the last page.", example = "false") boolean last,
        @Schema(description = "How many tickets match each chip (ALL, AT_RISK, IN_REVIEW, AUTO_CREATED) given the view and search, even when filtered.",
                example = "{\"ALL\": 4, \"AT_RISK\": 2, \"IN_REVIEW\": 1, \"AUTO_CREATED\": 0}")
        Map<String, Long> chipCounts)
{
    public static TicketListPageResponse of(Page<TicketListRow> page, Map<String, Long> chipCounts)
    {
        return new TicketListPageResponse(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages(), page.isFirst(), page.isLast(), chipCounts);
    }
}
