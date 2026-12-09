package com.supportdesk.guide.repository;

import com.supportdesk.guide.entity.Guide;
import org.springframework.data.jpa.repository.JpaRepository;

/** E7-S1: the library lists every guide, including one that has no published version yet. */
public interface GuideRepository extends JpaRepository<Guide, Long>
{
}
