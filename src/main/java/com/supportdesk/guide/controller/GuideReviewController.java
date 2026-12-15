package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideReviewDtos.DecisionRequest;
import com.supportdesk.guide.dto.GuideReviewDtos.DecisionResultDto;
import com.supportdesk.guide.dto.GuideReviewDtos.DiffView;
import com.supportdesk.guide.dto.GuideReviewDtos.GuideDiffDto;
import com.supportdesk.guide.dto.GuideReviewDtos.ReviewQueueItemDto;
import com.supportdesk.guide.service.GuideDecisionService;
import com.supportdesk.guide.service.GuideDiffService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasRole('REVIEWER')")
@RequiredArgsConstructor
public class GuideReviewController implements GuideReviewApi
{
    private final GuideDiffService diffService;
    private final GuideDecisionService decisionService;

    @Override
    public List<ReviewQueueItemDto> queue()
    {
        return diffService.queue();
    }

    @Override
    public GuideDiffDto diff(Long id, int version, DiffView view)
    {
        return diffService.diff(id, version, view);
    }

    @Override
    public DecisionResultDto decide(Long id, int version, DecisionRequest request)
    {
        return decisionService.decide(id, version, request);
    }
}
