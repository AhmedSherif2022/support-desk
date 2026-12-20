package com.supportdesk.monitor.dto;
import com.supportdesk.monitor.entity.MonitorJobRun;
import com.supportdesk.monitor.enums.JobTrigger;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public final class MonitorDtos
{
    private MonitorDtos()
    {
    }

    public record JobRunDto(
            @Schema(example = "12") Long id,
            @Schema(example = "SCHEDULE") JobTrigger trigger,
            @Schema(example = "2026-11-22T10:42:00Z") Instant startedAt,
            @Schema(description = "Null while the run is still going.", types = {"string", "null"}) Instant finishedAt,
            @Schema(example = "9") int rowsRead,
            @Schema(example = "7") int created,
            @Schema(example = "1") int duplicates,
            @Schema(example = "0") int grouped,
            @Schema(example = "1", description = "Rows with no error rule: each opened a ticket in Triage (E8-S1).") int unknownCodes,
            @Schema(example = "0", description = "Rows that threw and were set aside as FAILED.") int failed,
            @Schema(description = "Why the run stopped; null when it finished normally.", types = {"string", "null"}) String error)
    {
        public static JobRunDto from(MonitorJobRun run)
        {
            return new JobRunDto(run.getId(), run.getTrigger(), run.getStartedAt(), run.getFinishedAt(),
                    run.getRowsRead(), run.getCreated(), run.getDuplicates(), run.getGrouped(),
                    run.getUnknownCodes(), run.getFailed(), run.getError());
        }
    }
    @Schema(description = "E8-S4: every threshold that shapes how errors become tickets, in one place.")
    public record MonitorSettingsDto(
            @Schema(description = "Different customers needed before one incident is opened. Editable: "
                    + "PUT /api/admin/incident-settings.", example = "5") int groupSize,
            @Schema(description = "Errors must fall within this many minutes to be grouped. Editable: "
                    + "PUT /api/admin/incident-settings.", example = "15") int groupWindowMinutes,
            @Schema(description = "A repeat of the same code for the same customer within this many minutes joins "
                    + "the open ticket. Set in application.yml (supportdesk.monitor.duplicate-window).",
                    example = "1440") long duplicateWindowMinutes,
            @Schema(description = "How often the scheduled job runs, in seconds. Set in application.yml "
                    + "(supportdesk.monitor.interval).", example = "60") long jobIntervalSeconds,
            @Schema(description = "Most error rows one run reads.", example = "100") int batchSize,
            @Schema(description = "False when the scheduled job is switched off (Run job now still works).")
            boolean jobEnabled)
    {
    }
}
