package com.supportdesk.azure.repository;

import com.supportdesk.azure.entity.Escalation;
import org.springframework.data.jpa.repository.EntityGraph;
import com.supportdesk.azure.enums.SyncStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EscalationRepository extends JpaRepository<Escalation, Long>
{
    @EntityGraph(attributePaths = {"ticket", "escalatedBy"})
    Optional<Escalation> findByTicketId(Long ticketId);

    boolean existsByTicketId(Long ticketId);

    /** Member 2: the webhook finds the escalation by its Azure work item. */
    Optional<Escalation> findByWorkItemId(Long workItemId);

    /** E5-S4: one work item can serve several escalations (all the tickets that joined its incident, E5-S2). */
    @EntityGraph(attributePaths = {"ticket"})
    List<Escalation> findAllByWorkItemId(Long workItemId);

    /** E5-S2: escalations that joined this incident (also those still waiting for its work item number). */
    @EntityGraph(attributePaths = {"ticket"})
    List<Escalation> findByIncidentId(Long incidentId);

    /** E5-S6: the ones among these tickets escalated into an incident (E5-S2). */
    @Query("SELECT e.ticket.id FROM Escalation e WHERE e.incidentId IS NOT NULL AND e.ticket.id IN :ticketIds")
    List<Long> findTicketIdsInIncidents(@Param("ticketIds") Collection<Long> ticketIds);

    /** The ones among these tickets that were sent to SRE. */
    @Query("SELECT e.ticket.id FROM Escalation e WHERE e.ticket.id IN :ticketIds")
    List<Long> findTicketIdsIn(@Param("ticketIds") Collection<Long> ticketIds);

    /** E5-S4 reconciliation: the work items we believe are in sync. */
    @Query("SELECT DISTINCT e.workItemId FROM Escalation e WHERE e.syncStatus = :status AND e.workItemId IS NOT NULL")
    List<Long> findWorkItemIdsBySyncStatus(@Param("status") SyncStatus status);
}
