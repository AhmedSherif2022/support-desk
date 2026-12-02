package com.supportdesk.incident.repository;
import com.supportdesk.customer.enums.Platform;
import com.supportdesk.incident.entity.Incident;
import com.supportdesk.incident.enums.IncidentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.supportdesk.azure.enums.SyncStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface IncidentRepository extends JpaRepository<Incident, Long>
{
    /** The open incident for one failure group; the partial unique index guarantees there is at most one. */
    Optional<Incident> findByErrorCodeAndPlatformAndStatus(String errorCode, Platform platform, IncidentStatus status);

    /** E5-S2: the open incident for the same service and error code (oldest first, in case there are two platforms). */
    Optional<Incident> findFirstByServiceAndErrorCodeAndStatusOrderByIdAsc(String service, String errorCode,
                                                                           IncidentStatus status);

    /** E5-S4: the webhook finds the incident by its Azure work item. */
    Optional<Incident> findByWorkItemId(Long workItemId);

    /** E5-S4 reconciliation. */
    @Query("SELECT i.workItemId FROM Incident i WHERE i.syncStatus = :status AND i.workItemId IS NOT NULL")
    List<Long> findWorkItemIdsBySyncStatus(@Param("status") SyncStatus status);

    Page<Incident> findByStatusOrderByCreatedAtDescIdDesc(IncidentStatus status, Pageable pageable);

    Page<Incident> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
