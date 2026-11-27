package com.sejong.sjc_app.dto;

public record NoticeDetailResponse(
        Long id,
        String title,
        String content,
        String originalTitle,
        String originalContent,
        String language,
        String translationStatus
) {
}
