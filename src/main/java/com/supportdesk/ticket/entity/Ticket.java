package com.supportdesk.ticket.entity;
import com.supportdesk.ticket.enums.SlaState;
import com.supportdesk.ticket.enums.TicketOrigin;
import com.supportdesk.ticket.enums.TicketPriority;
import com.supportdesk.ticket.enums.TicketStatus;
import com.supportdesk.auth.entity.User;
import com.supportdesk.common.entity.BaseEntity;
import com.supportdesk.customer.entity.Customer;
import com.supportdesk.customer.enums.Platform;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.Duration;
import java.time.Instant;


@Entity
@Table(name = "tickets")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Ticket extends BaseEntity {


    @Column(nullable = false, unique = true)
    private Long ticketNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id")
    private Customer customer;


    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id")
    private TicketCategory category;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(nullable = false, length = 2000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private TicketPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private TicketStatus status = TicketStatus.NEW;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private TicketOrigin origin;


    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Platform platform;


    @Column(length = 40)
    private String errorCode;


    @Column(length = 40)
    private String reference;


    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_agent_id")
    private User assignedAgent;


    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_id")
    private User createdBy;



    @Column(nullable = false)
    private Instant slaStartedAt;

    @Column(nullable = false)
    private Instant slaDueAt;

    private Instant slaPausedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private SlaState slaState = SlaState.ON_TRACK;

    private Instant resolvedAt;

    private Instant closedAt;

    @Column(nullable = false)
    private int reopenCount;

    private Instant lastCustomerContactAt;

    @Column(nullable = false)
    private boolean errorCodeFromCategory;

    /** E8-S1: opened from an error code with no rule; the Guide Admin classifies it before agents see it in the queue. */
    @Column(nullable = false)
    private boolean triage;


    public Ticket(Long ticketNumber, Customer customer, TicketCategory category, String title,
                  String description, TicketPriority priority, TicketOrigin origin, Platform platform,
                  String errorCode, String reference, User createdBy, Instant slaStartedAt, Instant slaDueAt) {
        this.ticketNumber = ticketNumber;
        this.customer = customer;
        this.category = category;
        this.title = title;
        this.description = description;
        this.priority = priority;
        this.origin = origin;
        this.platform = platform;
        this.errorCode = errorCode;
        this.reference = reference;
        this.createdBy = createdBy;
        this.slaStartedAt = slaStartedAt;
        this.slaDueAt = slaDueAt;
    }


    public String displayNumber() {
        return "#" + ticketNumber;
    }


    public void moveTo(TicketStatus newStatus, Instant now) {
        if (slaPausedAt != null && newStatus != TicketStatus.WAITING_ON_CUSTOMER) {
            resumeSla(now);
        }
        // Entering "waiting on customer": stop the clock.
        if (newStatus == TicketStatus.WAITING_ON_CUSTOMER) {
            pauseSla(now);
        }
        if (newStatus == TicketStatus.RESOLVED) {
            resolvedAt = now;
        }
        if (newStatus == TicketStatus.CLOSED) {
            closedAt = now;
        }
        if (newStatus == TicketStatus.REOPENED) {
            reopenCount++;
            resolvedAt = null;
        }
        this.status = newStatus;
    }

    public void pauseSla(Instant now)
    {
        if (this.slaPausedAt == null && isOpen()) {
            this.slaPausedAt = now;
        }
    }

    public void resumeSla(Instant now)
    {
        if (this.slaPausedAt != null) {
            Duration paused = Duration.between(this.slaPausedAt, now);
            if (!paused.isNegative()) {
                this.slaDueAt = this.slaDueAt.plus(paused);
            }
            this.slaPausedAt = null;
        }
    }

    public boolean updateSlaState(SlaState newState)
    {
        if (this.slaState == newState) {
            return false;
        }
        this.slaState = newState;
        return true;
    }

    public void assignTo(User agent)
    {
        this.assignedAgent = agent;
    }

    public void recordCustomerContact(Instant when)
    {
        this.lastCustomerContactAt = when;
    }

    public void markErrorCodeAsCategoryDefault()
    {
        this.errorCodeFromCategory = true;
    }

    /**
     * E6-S3: a ticket that joins an incident becomes CRITICAL. Only the priority changes: status, SLA clock and the
     * rest of the lifecycle stay as they are (escalation is E5, postponed).
     */
    public boolean raisePriorityToCritical()
    {
        if (this.priority == TicketPriority.CRITICAL) {
            return false;
        }
        this.priority = TicketPriority.CRITICAL;
        return true;
    }

    /** The error the customer hit, given on the call or found in their logs. Null when only the category default is known. */
    public String customerErrorCode()
    {
        return errorCodeFromCategory ? null : errorCode;
    }

    /** E8-S1: from now on this ticket waits in Triage: out of the agent queue, grouping, service health and SLA job. */
    public void sendToTriage()
    {
        this.triage = true;
    }

    /**
     * E8-S1: a rule now covers this ticket's error code: it takes the rule's category, issue and priority and joins the agent
     * queue. The SLA starts again now, since agents could not see the ticket until this moment.
     */
    public void leaveTriage(TicketCategory newCategory, String newTitle, TicketPriority newPriority, Instant now,
                            Instant newDueAt)
    {
        this.triage = false;
        this.category = newCategory;
        this.title = newTitle;
        this.priority = newPriority;
        this.slaStartedAt = now;
        this.slaDueAt = newDueAt;
        this.slaPausedAt = null;
        this.slaState = SlaState.ON_TRACK;
    }

    public boolean isOpen()
    {
        return status.isOpen();
    }

    public boolean isSlaPaused()
    {
        return slaPausedAt != null;
    }
}
