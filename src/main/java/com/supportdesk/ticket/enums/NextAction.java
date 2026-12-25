package com.supportdesk.ticket.enums;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The one next step a ticket asks for (E3-S5). Shared by the queue rows and the ticket's pinned bar,
 * so both always name the same action.
 */
@Schema(enumAsRef = true, description = "The next action the ticket asks for, by status, and what the frontend calls for it. "
        + "A value with nothing to call is shown as information, not as a button.\n"
        + "- NEW: START_GUIDE when a guide fits (pick one from `GET /api/guides/recommended`, then call `POST /api/guide-runs`), otherwise PICK_UP_TICKET (take step PICK_UP_TICKET)\n"
        + "- TROUBLESHOOTING: ESCALATE (`GET /api/tickets/{number}/escalation/preview` for the dialog, then "
        + "`POST /api/tickets/{number}/escalation`). The agent "
        + "can still take the ticket's availableSteps (REQUEST_DETAILS, APPLY_FIX) or run a guide\n"
        + "- WAITING_ON_CUSTOMER: RESUME (take step DETAILS_RECEIVED)\n"
        + "- ESCALATED: WAIT_FOR_SRE, or ESCALATE when a guide ended in Escalate and the escalation was not sent yet\n"
        + "- REOPENED: WAIT_FOR_SRE (nothing to call). A rejected fix waits REOPENED until SRE reopens "
        + "the work item in Azure, which moves it back to WITH_SRE\n"
        + "- WITH_SRE: WAIT_FOR_SRE, or ASK_SRE_FOR_UPDATE once the SLA is at risk or breached "
        + "(`POST /api/tickets/{number}/sre-update-requests`, once an hour). A ticket that follows an incident always "
        + "gets WAIT_FOR_SRE: it waits for the incident fix\n"
        + "- SRE_FIXED: WAIT_FOR_REVIEW (nothing to call; the fix is on its way to review)\n"
        + "- IN_REVIEW: CONFIRM_FIX ('Call and confirm' in the pinned bar): the agent calls the customer, or a Reviewer checks, then approves or rejects the fix "
        + "(`POST /api/review/tickets/{number}/steps` with REVIEWER_APPROVES or REVIEWER_REJECTS)\n"
        + "- RESOLVED: ARCHIVE (take step ARCHIVE)\n"
        + "- CLOSED: none (null)")
public enum NextAction
{
    START_GUIDE("Start guide"),
    PICK_UP_TICKET("Pick up ticket"),
    ESCALATE("Escalate"),
    RESUME("Resume"),
    WAIT_FOR_SRE("Wait for SRE"),
    ASK_SRE_FOR_UPDATE("Ask SRE for update"),
    WAIT_FOR_REVIEW("Wait for review"),
    CONFIRM_FIX("Call and confirm"),
    ARCHIVE("Archive");

    private final String label;

    NextAction(String label)
    {
        this.label = label;
    }

    public String label()
    {
        return label;
    }

    /** Null for a closed ticket: nothing is left to do. */
    public static NextAction resolve(TicketStatus status, SlaState sla, boolean guideAvailable, boolean inIncident,
                                     boolean notSentToSre)
    {
        return switch (status) {
            case NEW -> guideAvailable ? START_GUIDE : PICK_UP_TICKET;
            case TROUBLESHOOTING -> ESCALATE;
            case WAITING_ON_CUSTOMER -> RESUME;
            case ESCALATED -> notSentToSre ? ESCALATE : WAIT_FOR_SRE;
            // A rejected fix (Reopened) goes back to SRE: Fix failed.
            case REOPENED -> WAIT_FOR_SRE;
            // Waiting on SRE is fine until the SLA is in danger; then the agent chases them, unless the ticket
            // follows an incident, which waits for the incident fix (E5-S6).
            case WITH_SRE -> !inIncident && (sla == SlaState.AT_RISK || sla == SlaState.BREACHED)
                    ? ASK_SRE_FOR_UPDATE : WAIT_FOR_SRE;
            case SRE_FIXED -> WAIT_FOR_REVIEW;
            case IN_REVIEW -> CONFIRM_FIX;
            case RESOLVED -> ARCHIVE;
            case CLOSED -> null;
        };
    }
}
