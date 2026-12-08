package com.supportdesk.incident.entity;
import com.supportdesk.auth.entity.User;
import com.supportdesk.azure.enums.SyncStatus;
import com.supportdesk.common.entity.BaseEntity;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.incident.enums.IncidentSource;
import com.supportdesk.incident.enums.IncidentStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * E6-S3: one grouped outage — the same error code on the same platform, hit by many different customers within the
 * grouping window. Tickets join it through {@link IncidentTicket}. E5 is postponed: no Azure work item here yet.
 */
@Entity
@Table(name = "incident")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Incident extends BaseEntity
{
    @Column(name = "error_code", nullable = false, length = 40)
    private String errorCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Platform platform;

    @Column(nullable = false, length = 40)
    private String service;                           // e.g. PAYMENTS, from the detected errors

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private IncidentStatus status = IncidentStatus.OPEN;

    @Column(name = "affected_customer_count", nullable = false)
    private int affectedCustomerCount;

    @Column(name = "first_occurred_at", nullable = false)
    private Instant firstOccurredAt;                  // earliest linked error

    @Column(name = "last_occurred_at", nullable = false)
    private Instant lastOccurredAt;                   // latest linked error

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    // ---- Manual incidents: AUTO rows leave title, description and createdBy empty.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private IncidentSource source = IncidentSource.AUTO;

    @Column(length = 150)
    private String title;

    @Column(length = 1000)
    private String description;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_id")
    private User createdBy;

    // ---- E5 (Member 2): the incident's own Azure work item. Null until the outbox created it.
    @Column(name = "work_item_id")
    private Long workItemId;

    @Column(name = "azure_state", length = 40)
    private String azureState;

    @Column(name = "azure_revision")
    private Integer azureRevision;

    @Enumerated(EnumType.STRING)
    @Column(name = "sync_status", length = 10)
    private SyncStatus syncStatus;                    // null = no work item asked for yet


    public Incident(String errorCode, Platform platform, String service, Instant firstOccurredAt, Instant lastOccurredAt)
    {
        this.errorCode = errorCode;
        this.platform = platform;
        this.service = service;
        this.firstOccurredAt = firstOccurredAt;
        this.lastOccurredAt = lastOccurredAt;
    }


    /** An incident an agent opens by hand. The error window starts at {@code startedAt} and ends now. */
    public static Incident manual(String errorCode, Platform platform, String service, String title, String description,
                                  User createdBy, Instant startedAt, Instant now)
    {
        Incident incident = new Incident(errorCode, platform, service, startedAt, now);
        incident.source = IncidentSource.MANUAL;
        incident.title = title;
        incident.description = description;
        incident.createdBy = createdBy;
        return incident;
    }

    /** Tickets were linked by hand: only the distinct customer count changes, not the error window. */
    public void updateAffectedCustomerCount(int affectedCustomerCount)
    {
        this.affectedCustomerCount = affectedCustomerCount;
    }

    /** Called after tickets were linked: widens the error window and refreshes the distinct customer count. */
    public void recordLinkedErrors(Instant earliest, Instant latest, int affectedCustomerCount)
    {
        if (earliest.isBefore(firstOccurredAt)) {
            firstOccurredAt = earliest;
        }
        if (latest.isAfter(lastOccurredAt)) {
            lastOccurredAt = latest;
        }
        this.affectedCustomerCount = affectedCustomerCount;
    }

    /** E5-S2: the work item was queued in the outbox. */
    public void markWorkItemQueued()
    {
        if (this.syncStatus == null) {
            this.syncStatus = SyncStatus.PENDING;
        }
    }

    /** E5-S2: Azure created the work item (or S4 reconciled it). */
    public void markWorkItemSynced(long workItemId, String state, int revision)
    {
        this.workItemId = workItemId;
        this.azureState = state;
        this.azureRevision = revision;
        this.syncStatus = SyncStatus.SYNCED;
    }

    /** E5-S4: a newer revision arrived from Azure. */
    public void applyAzureChange(String state, int revision)
    {
        if (state != null) {
            this.azureState = state;
        }
        this.azureRevision = revision;
    }

    public void markSreFixed()
    {
        this.status = IncidentStatus.SRE_FIXED;
    }

    public void resolve(Instant now)
    {
        this.status = IncidentStatus.RESOLVED;
        this.resolvedAt = now;
    }

    public boolean isOpen()
    {
        return status == IncidentStatus.OPEN;
    }
}
