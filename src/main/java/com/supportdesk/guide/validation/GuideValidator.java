package com.supportdesk.guide.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.supportdesk.guide.entity.GuideTree;

import java.util.List;

/**
 * E7 contract: the one check all four members share. Member 1 implements it (S3); Member 2 blocks a save and a submit
 * on it, Member 3 marks the unreachable steps with it, Member 4 blocks a publish on it.
 */
public interface GuideValidator
{
    /**
     * A tree that already exists as a GuideTree. Only UNREACHABLE can still be found here: GuideTree's constructor
     * refuses to exist with a missing start, an empty question, an empty answer, a missing target or a loop, so those
     * trees never reach this method.
     */
    List<GuideProblem> validate(GuideTree tree);

    /**
     * The editor's JSON as it arrived, before it becomes a GuideTree. This is the method that finds every problem
     * type, because GuideTree throws on an invalid tree instead of returning it. An empty list means the JSON is a
     * valid tree.
     */
    List<GuideProblem> validate(JsonNode tree);
}
