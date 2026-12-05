package com.supportdesk.ticket.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record OpenByCategoryResponse(
        @Schema(description = "Open ticket counts grouped by top-level category.")
        List<CategoryCount> categories,
        @Schema(description = "Total number of open tickets assigned to the agent.", example = "3")
        long totalOpen
) {
    public record CategoryCount(
            @Schema(example = "AUTHENTICATION") String code,
            @Schema(example = "Authentication") String name,
            @Schema(example = "3") long openCount
    ) {}
}
