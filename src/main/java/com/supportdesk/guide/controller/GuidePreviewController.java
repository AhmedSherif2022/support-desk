package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideEditorDtos.PreviewDto;
import com.supportdesk.guide.dto.GuideEditorDtos.PreviewRequest;
import com.supportdesk.guide.service.GuidePreviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasAnyRole('GUIDE_ADMIN', 'REVIEWER')")
@RequiredArgsConstructor
public class GuidePreviewController implements GuidePreviewApi
{
    private final GuidePreviewService previewService;

    @Override
    public PreviewDto preview(Long id, int version, PreviewRequest request)
    {
        return previewService.preview(id, version, request.answers(), request.errorCode());
    }
}
