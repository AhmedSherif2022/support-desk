package com.supportdesk.guide.validation;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * E7 contract: what can be wrong with a guide version's tree. Member 1 owns the checks (S3); Member 2 blocks a save
 * and a submit on them, Member 3 marks the unreachable steps with them, Member 4 blocks a publish on them.
 */
@Schema(enumAsRef = true, description = "One thing wrong with a guide tree.\n"
        + "- MISSING_START: the tree has no start step, or the start step it names does not exist\n"
        + "- EMPTY_QUESTION: a step has no question text\n"
        + "- EMPTY_ANSWER: a step has no answers, or an answer has no key or label\n"
        + "- MISSING_TARGET: an answer leads to a step or outcome that does not exist, or nowhere at all\n"
        + "- LOOP: following the answers comes back to a step it already passed\n"
        + "- UNREACHABLE: no route from the start step reaches this step\n"
        + "- EMPTY_OUTCOME: an outcome has no result text or no customer script\n"
        + "- TOO_LONG: a step, answer or outcome key is over 60 characters, or a customer script over 1,985")
public enum GuideProblemType
{
    MISSING_START,
    EMPTY_QUESTION,
    EMPTY_ANSWER,
    MISSING_TARGET,
    LOOP,
    UNREACHABLE,
    EMPTY_OUTCOME,
    TOO_LONG
}
