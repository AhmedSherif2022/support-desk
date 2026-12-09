package com.supportdesk.guide.repository;

import com.supportdesk.guide.entity.GuideRun;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface GuideRunRepository extends JpaRepository<GuideRun, Long>
{
    Optional<GuideRun> findByTicketIdAndCompletedAtIsNull(Long ticketId);

    List<GuideRun> findByTicketIdOrderByStartedAtDescIdDesc(Long ticketId);

    // Answer and Previous rewrite the run's answers; two tabs at once would otherwise interleave them.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GuideRun> findLockedById(Long id);

    /**
     * E7-S1: runs and resolve rate per guide, for the library. One grouped query instead of one per guide.
     * A row is [guideId, runs, completed, resolved]; completed counts the runs that finished with an outcome, and
     * resolved the ones whose outcome was RESOLVED.
     */
    @Query(value = """
            SELECT v.guide_id                                                AS guide_id,
                   count(s.id)                                               AS runs,
                   count(s.outcome_type)                                     AS completed,
                   count(s.id) FILTER (WHERE s.outcome_type = 'RESOLVED')     AS resolved
            FROM guide_versions v
            LEFT JOIN troubleshooting_sessions s ON s.guide_version_id = v.id
            GROUP BY v.guide_id
            """, nativeQuery = true)
    List<Object[]> runStatsByGuide();
}
