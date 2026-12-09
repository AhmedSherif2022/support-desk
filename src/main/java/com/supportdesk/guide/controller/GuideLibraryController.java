package com.supportdesk.guide.controller;

import com.supportdesk.guide.dto.GuideLibraryDtos.GuideLibraryDetailDto;
import com.supportdesk.guide.dto.GuideLibraryDtos.GuideLibraryItemDto;
import com.supportdesk.guide.service.GuideLibraryService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasAnyRole('GUIDE_ADMIN', 'REVIEWER')")
@RequiredArgsConstructor
public class GuideLibraryController implements GuideLibraryApi
{
    private final GuideLibraryService guideLibraryService;

    @Override
    public List<GuideLibraryItemDto> library()
    {
        return guideLibraryService.library();
    }

    @Override
    public GuideLibraryDetailDto guide(Long id)
    {
        return guideLibraryService.guide(id);
    }
}
