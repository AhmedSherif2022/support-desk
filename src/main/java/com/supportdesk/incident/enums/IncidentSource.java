package com.supportdesk.incident.enums;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(enumAsRef = true, description = "Who opened the incident.\n"
        + "- AUTO: the monitor job, after enough customers hit the same error\n"
        + "- MANUAL: an agent, with POST /api/incidents")
public enum IncidentSource
{
    AUTO,
    MANUAL
}
