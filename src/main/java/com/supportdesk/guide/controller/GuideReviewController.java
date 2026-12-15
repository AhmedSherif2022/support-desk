package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideReviewDtos.DiffView;
import com.supportdesk.guide.dto.GuideReviewDtos.GuideDiffDto;
import com.supportdesk.guide.dto.GuideReviewDtos.ReviewQueueItemDto;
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
}
