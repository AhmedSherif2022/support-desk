package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideLibraryDtos.GuideProblemDto;
import com.supportdesk.guide.service.GuideLibraryService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasRole('GUIDE_ADMIN')")
@RequiredArgsConstructor
public class GuideProblemsController implements GuideProblemsApi
{
    private final GuideLibraryService guideLibraryService;

    @Override
    public List<GuideProblemDto> problems(Long id, int version)
    {
        return guideLibraryService.problems(id, version);
    }
}
