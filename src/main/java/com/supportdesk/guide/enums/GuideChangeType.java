package com.supportdesk.guide.enums;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * E7 contract: one typed change between the live version and the version under review. Member 3 builds the list (S5);
 * Member 4 may show the count on the decision screen.
 */
@Schema(enumAsRef = true, description = "One typed difference between the live version and the proposed one.\n"
        + "- STEP_ADDED: the proposed version has a step the live version does not\n"
        + "- STEP_REMOVED: the live version has a step the proposed version drops\n"
        + "- STEP_REWORDED: the same step, with a different question, answer label or hints\n"
        + "- ROUTE_ADDED: an answer that leads somewhere new (a step or an outcome), or a new start step\n"
        + "- ROUTE_REMOVED: an answer that no longer leads where it did, or the old start step\n"
        + "- OUTCOME_CHANGED: the same outcome, with a different type, result or customer script\n"
        + "- OUTCOME_ADDED: a new outcome, with its type, result and customer script")
public enum GuideChangeType
{
    STEP_ADDED,
    STEP_REMOVED,
    STEP_REWORDED,
    ROUTE_ADDED,
    ROUTE_REMOVED,
    OUTCOME_CHANGED,
    OUTCOME_ADDED
}
