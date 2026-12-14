package com.supportdesk.guide.repository;

import com.supportdesk.guide.entity.Guide;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

/** E7-S1: the library lists every guide, including one that has no published version yet. */
public interface GuideRepository extends JpaRepository<Guide, Long>
{
    boolean existsByTitleIgnoreCase(String title);

    /** E7-S2: locks the guide row, so two Guide Admins cannot open two drafts of it at the same moment. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM Guide g WHERE g.id = :id")
    Optional<Guide> findForUpdate(@Param("id") Long id);
}
