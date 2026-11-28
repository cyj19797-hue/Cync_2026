package com.sejong.sjc_app.controller;

import com.sejong.sjc_app.domain.StudentCouncilNotice;
import com.sejong.sjc_app.dto.NoticeDetailResponse;
import com.sejong.sjc_app.repository.StudentCouncilNoticeRepository;
import com.sejong.sjc_app.service.AzureBlobStorageService;
import com.sejong.sjc_app.service.NoticeTranslationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import com.sejong.sjc_app.service.EventDateRules;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/notices/council")
@RequiredArgsConstructor
public class StudentCouncilNoticeController {

    private final StudentCouncilNoticeRepository repository;
    private final AzureBlobStorageService azureBlobStorageService;
    private final NoticeTranslationService noticeTranslationService;

    @GetMapping
    public List<StudentCouncilNotice> getNotices() {
        return repository.findAll();
    }

    @GetMapping("/{id}")
    public StudentCouncilNotice getNotice(@PathVariable Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "공지를 찾을 수 없습니다."));
    }

    @GetMapping(path = "/{id}", params = "lang")
    @PreAuthorize("isAuthenticated()")
    public NoticeDetailResponse getLocalizedNotice(@PathVariable Long id, @RequestParam String lang) {
        return noticeTranslationService.getCouncilNotice(id, lang);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public StudentCouncilNotice createNotice(@RequestParam String title,
                                             @RequestParam String content,
                                             @RequestParam String authorId,
                                             @RequestParam String authorName,
                                             @RequestParam(required = false) MultipartFile image,
                                             @RequestParam(required = false) LocalDate eventStartDate,
                                             @RequestParam(required = false) LocalDate eventEndDate) throws IOException {

        LocalDate[] dates = EventDateRules.normalize(eventStartDate, eventEndDate);

        String imageUrl = null;
        if (image != null && !image.isEmpty()) {
            imageUrl = azureBlobStorageService.uploadImage(image);
        }

        StudentCouncilNotice notice = StudentCouncilNotice.builder()
                .title(title)
                .content(content)
                .imageUrl(imageUrl)
                .authorId(authorId)
                .authorName(authorName)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .eventStartDate(dates[0])
                .eventEndDate(dates[1])
                .build();
        return repository.save(notice);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public StudentCouncilNotice updateNotice(@PathVariable Long id,
                                             @RequestParam String title,
                                             @RequestParam String content,
                                             @RequestParam(required = false) MultipartFile image,
                                             @RequestParam(required = false) LocalDate eventStartDate,
                                             @RequestParam(required = false) LocalDate eventEndDate,
                                             @RequestParam(defaultValue = "false") boolean clearEventDate) throws IOException {

        StudentCouncilNotice notice = repository.findById(id)
                .orElseThrow(() -> new RuntimeException("공지를 찾을 수 없습니다."));

        String imageUrl = notice.getImageUrl();
        if (image != null && !image.isEmpty()) {
            imageUrl = azureBlobStorageService.uploadImage(image);
        }

        // 날짜: clearEventDate=true면 삭제, 날짜 파라미터가 없으면 기존 값 유지, 있으면 새 값으로 교체
        LocalDate newStart = notice.getEventStartDate();
        LocalDate newEnd = notice.getEventEndDate();
        if (clearEventDate) {
            newStart = null;
            newEnd = null;
        } else if (eventStartDate != null || eventEndDate != null) {
            LocalDate[] dates = EventDateRules.normalize(eventStartDate, eventEndDate);
            newStart = dates[0];
            newEnd = dates[1];
        }

        StudentCouncilNotice updated = StudentCouncilNotice.builder()
                .id(notice.getId())
                .title(title)
                .content(content)
                .imageUrl(imageUrl)
                .authorId(notice.getAuthorId())
                .authorName(notice.getAuthorName())
                .createdAt(notice.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .eventStartDate(newStart)
                .eventEndDate(newEnd)
                .build();

        return repository.save(updated);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public String deleteNotice(@PathVariable Long id) {
        repository.deleteById(id);
        return "삭제 완료";
    }
}
