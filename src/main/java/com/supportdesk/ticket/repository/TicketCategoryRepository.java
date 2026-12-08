package com.supportdesk.ticket.repository;

import com.supportdesk.ticket.entity.TicketCategory;
import com.supportdesk.ticket.enums.TicketStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;


public interface TicketCategoryRepository extends JpaRepository<TicketCategory, Long> {


    @EntityGraph(attributePaths = "parent")   // also load the parent category in the same query
    Optional<TicketCategory> findByCodeIgnoreCase(String code);


    @EntityGraph(attributePaths = "parent")
    List<TicketCategory> findByActiveTrueOrderByNameAsc();


    // Admin screens: every category (active or not), top-level ones and the sub-categories under one parent.
    List<TicketCategory> findByParentIsNullOrderByNameAsc();

    List<TicketCategory> findByParentIdOrderByNameAsc(Long parentId);

    @EntityGraph(attributePaths = "parent")
    List<TicketCategory> findByParentIsNotNullOrderByNameAsc();

    boolean existsByCodeIgnoreCase(String code);

    /** Categories whose tickets fall back to this error code (manual incidents check the code is a known one). */
    List<TicketCategory> findByDefaultErrorCodeIgnoreCase(String defaultErrorCode);

    @Query("SELECT p.code AS code, p.name AS name, COUNT(DISTINCT t.id) AS openCount "
            + "FROM TicketCategory p "
            + "LEFT JOIN TicketCategory sub ON sub.parent = p "
            + "LEFT JOIN Ticket t ON (t.category = sub OR t.category = p) "
            + "  AND t.assignedAgent.id = :agentId "
            + "  AND t.status NOT IN :closedStatuses "
            + "WHERE p.parent IS NULL "
            + "GROUP BY p.id, p.code, p.name "
            + "ORDER BY p.name ASC")
    List<CategoryOpenCountProjection> countOpenByParentCategoryForAgent(
            @Param("agentId") Long agentId,
            @Param("closedStatuses") Collection<TicketStatus> closedStatuses);

    interface CategoryOpenCountProjection
    {
        String getCode();

        String getName();

        long getOpenCount();
    }
}
