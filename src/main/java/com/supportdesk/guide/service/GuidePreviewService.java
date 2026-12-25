package com.supportdesk.guide.service;

import com.supportdesk.common.enums.ErrorCode;
import com.supportdesk.common.exception.BusinessRuleException;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewAnswerDto;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewDto;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewOutcomeDto;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewStepDto;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewTakenDto;
import com.supportdesk.guide.entity.GuideTree;
import com.supportdesk.guide.entity.GuideTree.AtOutcome;
import com.supportdesk.guide.entity.GuideTree.AtStep;
import com.supportdesk.guide.entity.GuideTree.Walk;
import com.supportdesk.guide.entity.GuideVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * E7-S4: walks any version of a guide (a draft too) the way an agent's run would, from the given answers. Read-only:
 * no run, no answers, no audit is stored, so a Guide Admin or Reviewer can try every branch freely.
 */
@Service
@RequiredArgsConstructor
public class GuidePreviewService
{
    private final GuideEditorService editor;

    @Transactional(readOnly = true)
    public PreviewDto preview(Long guideId, int versionNumber, List<String> answers, String errorCode)
    {
        GuideVersion version = editor.find(guideId, versionNumber);
        Walk walk;
        try {
            walk = version.getTree().walk(answers == null ? List.of() : answers);
        } catch (IllegalStateException e) {
            throw new BusinessRuleException(ErrorCode.INVALID_GUIDE_ROUTE, e.getMessage() + ".");
        }

        List<PreviewTakenDto> taken = walk.taken().stream()
                .map(t -> new PreviewTakenDto(t.stepKey(), t.step().question(), t.step().questionAr(),
                        t.answer().key(), t.answer().label(), t.answer().labelAr()))
                .toList();
        if (walk.position() instanceof AtOutcome at) {
            return new PreviewDto(versionNumber, version.getState(), taken, true, null,
                    new PreviewOutcomeDto(at.key(), at.outcome().type(), at.outcome().result(),
                            at.outcome().customerScript(), at.outcome().resultAr(), at.outcome().customerScriptAr()));
        }
        AtStep at = (AtStep) walk.position();
        return new PreviewDto(versionNumber, version.getState(), taken, false, step(at, errorCode), null);
    }

    private static PreviewStepDto step(AtStep at, String errorCode)
    {
        GuideTree.Step step = at.step();
        GuideTree.Hint hint = errorCode == null || errorCode.isBlank() ? null
                : step.hintFor(errorCode.trim()).orElse(null);
        return new PreviewStepDto(at.key(), step.question(), step.questionAr(),
                step.answers().stream()
                        .map(a -> new PreviewAnswerDto(a.key(), a.label(), a.labelAr(), a.next(), a.outcome()))
                        .toList(),
                hint == null ? null : hint.text(), hint == null ? null : hint.textAr());
    }
}
