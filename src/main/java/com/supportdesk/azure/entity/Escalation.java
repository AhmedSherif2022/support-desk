package com.supportdesk.azure.entity;

import com.supportdesk.auth.entity.User;
import com.supportdesk.azure.client.AzureDevOpsClient.WorkItem;
import com.supportdesk.azure.enums.EscalationUrgency;
import com.supportdesk.azure.enums.SyncStatus;
import com.supportdesk.common.entity.BaseEntity;
import com.supportdesk.ticket.entity.Ticket;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * E5-S1: a ticket handed to SRE. One per ticket. Holds the agent's reason and urgency and the Azure DevOps work item
 * once the outbox worker has created it (E5-S3). Members 2 and 3 read and update the Azure fields.
 */
@Entity
@Table(name = "escalation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Escalation extends BaseEntity
{
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ticket_id", unique = true)
    private Ticket ticket;

    @Column(nullable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EscalationUrgency urgency;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "escalated_by_id")
    private User escalatedBy;                           // null when the system escalates (E6-S4)

    @Column(nullable = false)
    private Instant escalatedAt;

    private Long workItemId;                            // null until Azure confirms

    @Column(length = 40)
    private String azureState;

    private Integer azureRevision;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private SyncStatus syncStatus = SyncStatus.PENDING;

    private Instant lastSyncedAt;

    // ---- E5-S4 (Member 2): what SRE reports back. Only comments tagged public ever reach latestPublicUpdate.
    @Column(length = 200)
    private String sreOwner;

    @Column(columnDefinition = "TEXT")
    private String latestPublicUpdate;

    @Column(columnDefinition = "TEXT")
    private String rcaSummary;

    // ---- E5-S2 (Member 2): set when the ticket joined an open incident instead of getting its own work item.
    private Long incidentId;

    // ---- E5-S6 (Member 3): the last time the agent asked SRE for an update (one per hour).
    private Instant lastUpdateRequestedAt;

    public Escalation(Ticket ticket, String reason, EscalationUrgency urgency, User escalatedBy, Instant now)
    {
        this.ticket = ticket;
        this.reason = reason;
        this.urgency = urgency;
        this.escalatedBy = escalatedBy;
        this.escalatedAt = now;
    }

    /** The work item exists in Azure: show its number and state, "synced" (E5-S1). */
    public void markSynced(WorkItem workItem, Instant now)
    {
        this.workItemId = workItem.id();
        this.azureState = workItem.state();
        this.azureRevision = workItem.revision();
        this.syncStatus = SyncStatus.SYNCED;
        this.lastSyncedAt = now;
    }

    /**
     * E5-S2: this ticket shares the incident's work item. workItemId may still be null when the incident's work item
     * is waiting in the outbox; {@link #syncFromIncident} fills it in later.
     */
    public void joinIncident(Long incidentId, Long workItemId, String azureState, Integer azureRevision, Instant now)
    {
        this.incidentId = incidentId;
        if (workItemId != null) {
            this.workItemId = workItemId;
            this.azureState = azureState;
            this.azureRevision = azureRevision;
            this.syncStatus = SyncStatus.SYNCED;
            this.lastSyncedAt = now;
        }
    }

    /** E5-S2: the incident's work item was just created. */
    public void syncFromIncident(WorkItem workItem, Instant now)
    {
        markSynced(workItem, now);
    }

    /**
     * E5-S4: take what Azure just told us. Null values keep what we already have (a webhook for a state change has
     * no comment). The caller has already checked the revision is newer.
     */
    public void applyAzureChange(String state, int revision, String owner, String publicUpdate, String rca, Instant now)
    {
        if (state != null) {
            this.azureState = state;
        }
        this.azureRevision = revision;
        if (owner != null) {
            this.sreOwner = owner;
        }
        if (publicUpdate != null) {
            this.latestPublicUpdate = publicUpdate;
        }
        if (rca != null) {
            this.rcaSummary = rca;
        }
        this.syncStatus = SyncStatus.SYNCED;
        this.lastSyncedAt = now;
    }

    /** E5-S6: the agent asked SRE for an update now. */
    public void recordUpdateRequest(Instant now)
    {
        this.lastUpdateRequestedAt = now;
    }

    /** Gave up after the maximum attempts (E5-S3). */
    public void markFailed()
    {
        this.syncStatus = SyncStatus.FAILED;
    }
}
