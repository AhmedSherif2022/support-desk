package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideEditorDtos.CreateGuideRequest;
import com.supportdesk.guide.dto.GuideEditorDtos.EditorVersionDto;
import com.supportdesk.guide.dto.GuideEditorDtos.MatchCountDto;
import com.supportdesk.guide.dto.GuideEditorDtos.SaveVersionRequest;
import com.supportdesk.guide.dto.GuideEditorDtos.SubmitRequest;
import com.supportdesk.guide.service.GuideEditorService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@RequiredArgsConstructor
public class GuideAdminController implements GuideAdminApi
{
    private final GuideEditorService editor;

    @Override
    public EditorVersionDto createGuide(CreateGuideRequest request)
    {
        return editor.createGuide(request);
    }

    @Override
    public EditorVersionDto createDraft(Long id)
    {
        return editor.createDraft(id);
    }

    @Override
    public EditorVersionDto version(Long id, int version)
    {
        return editor.version(id, version);
    }

    @Override
    public EditorVersionDto save(Long id, int version, SaveVersionRequest request)
    {
        return editor.save(id, version, request);
    }

    @Override
    public MatchCountDto matchCount(Long id, int version)
    {
        return editor.matchCount(id, version);
    }

    @Override
    public EditorVersionDto submit(Long id, int version, SubmitRequest request)
    {
        return editor.submit(id, version, request.reason());
    }

    @Override
    public EditorVersionDto rollback(Long id, int version)
    {
        return editor.rollback(id, version);
    }
}
