package com.supportdesk.guide.repository;

import com.supportdesk.guide.entity.GuideVersion;
import com.supportdesk.guide.enums.GuideVersionState;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface GuideVersionRepository extends JpaRepository<GuideVersion, Long>
{
    // shortcut: matching runs in Java over every live guide; move it into SQL once the library passes a few hundred guides.
    @EntityGraph(attributePaths = {"guide", "guide.platforms", "guide.errorCodes"})
    List<GuideVersion> findByState(GuideVersionState state);

    Optional<GuideVersion> findByGuideIdAndState(Long guideId, GuideVersionState state);

    // E7-S1: the guide screen shows the live version and the one being edited or reviewed, newest first.
    List<GuideVersion> findByGuideIdOrderByVersionNumberDesc(Long guideId);

    Optional<GuideVersion> findByGuideIdAndVersionNumber(Long guideId, int versionNumber);

    // E7-S2: one open version per guide (DRAFT, IN_REVIEW or SCHEDULED), and the next version number.
    boolean existsByGuideIdAndStateIn(Long guideId, java.util.Collection<GuideVersionState> states);

    @org.springframework.data.jpa.repository.Query(
            "SELECT coalesce(max(v.versionNumber), 0) FROM GuideVersion v WHERE v.guide.id = :guideId")
    int maxVersionNumber(@org.springframework.data.repository.query.Param("guideId") Long guideId);

    // E7-S6: SCHEDULED versions whose publish time has come, oldest first (index ix_guide_versions_due).
    @EntityGraph(attributePaths = "guide")
    List<GuideVersion> findByStateAndPublishAtLessThanEqualOrderByPublishAtAsc(GuideVersionState state, Instant now);
}
