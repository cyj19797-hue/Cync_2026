package com.sejong.sjc_app.service;

import com.sejong.sjc_app.domain.AppNotice;
import com.sejong.sjc_app.domain.NoticeTranslation;
import com.sejong.sjc_app.domain.SchoolNotice;
import com.sejong.sjc_app.domain.StudentCouncilNotice;
import com.sejong.sjc_app.dto.NoticeDetailResponse;
import com.sejong.sjc_app.repository.AppNoticeRepository;
import com.sejong.sjc_app.repository.NoticeTranslationRepository;
import com.sejong.sjc_app.repository.SchoolNoticeRepository;
import com.sejong.sjc_app.repository.StudentCouncilNoticeRepository;
import com.sejong.sjc_app.service.translation.NoticeTranslationClient;
import com.sejong.sjc_app.service.translation.TranslationUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class NoticeTranslationService {

    private final SchoolNoticeRepository schoolNoticeRepository;
    private final StudentCouncilNoticeRepository studentCouncilNoticeRepository;
    private final AppNoticeRepository appNoticeRepository;
    private final NoticeTranslationRepository noticeTranslationRepository;
    private final NoticeTranslationClient translationClient;

    @Transactional
    public NoticeDetailResponse getSchoolNotice(Long id, String lang) {
        String language = normalizeLanguage(lang);
        SchoolNotice notice = (language.equals("en")
                ? schoolNoticeRepository.findByIdForTranslation(id)
                : schoolNoticeRepository.findById(id)).orElseThrow(NoticeTranslationService::notFound);
        return detail("SCHOOL", notice.getId(), notice.getTitle(), notice.getContent(), language);
    }

    @Transactional
    public NoticeDetailResponse getCouncilNotice(Long id, String lang) {
        String language = normalizeLanguage(lang);
        StudentCouncilNotice notice = (language.equals("en")
                ? studentCouncilNoticeRepository.findByIdForTranslation(id)
                : studentCouncilNoticeRepository.findById(id)).orElseThrow(NoticeTranslationService::notFound);
        return detail("COUNCIL", notice.getId(), notice.getTitle(), notice.getContent(), language);
    }

    @Transactional
    public NoticeDetailResponse getAppNotice(Long id, String lang) {
        String language = normalizeLanguage(lang);
        AppNotice notice = (language.equals("en")
                ? appNoticeRepository.findByIdForTranslation(id)
                : appNoticeRepository.findById(id)).orElseThrow(NoticeTranslationService::notFound);
        return detail("APP", notice.getId(), notice.getTitle(), notice.getContent(), language);
    }

    private NoticeDetailResponse detail(String type, Long id, String title, String content, String language) {
        if (language.equals("ko") || content == null || content.isBlank()) {
            return original(id, title, content, language, "ORIGINAL");
        }

        // The source row was loaded with PESSIMISTIC_WRITE as the first notice lookup.
        // The lock spans this cache lookup and the bounded translation request, so a
        // concurrent miss on another application instance waits for the cached result.
        String sourceHash = sourceHash(title, content);
        Optional<NoticeTranslation> existing = noticeTranslationRepository
                .findByNoticeTypeAndNoticeIdAndTargetLanguage(type, id, language);
        if (existing.isPresent() && sourceHash.equals(existing.get().getSourceHash())) {
            NoticeTranslation cached = existing.get();
            return new NoticeDetailResponse(id, cached.getTranslatedTitle(), cached.getTranslatedContent(),
                    title, content, language, "TRANSLATED");
        }

        NoticeTranslationClient.Translation translated;
        try {
            translated = translationClient.translate(title, content, language);
        } catch (TranslationUnavailableException unavailable) {
            // Never cache a failure or overwrite the original notice with a fallback.
            return original(id, title, content, language, "UNAVAILABLE");
        }

        LocalDateTime now = LocalDateTime.now();
        NoticeTranslation cache = NoticeTranslation.builder()
                .id(existing.map(NoticeTranslation::getId).orElse(null))
                .noticeType(type)
                .noticeId(id)
                .targetLanguage(language)
                .sourceHash(sourceHash)
                .translatedTitle(translated.title())
                .translatedContent(translated.content())
                .createdAt(existing.map(NoticeTranslation::getCreatedAt).orElse(now))
                .updatedAt(now)
                .build();
        noticeTranslationRepository.save(cache);
        return new NoticeDetailResponse(id, translated.title(), translated.content(),
                title, content, language, "TRANSLATED");
    }

    private static NoticeDetailResponse original(Long id, String title, String content,
                                                  String language, String status) {
        return new NoticeDetailResponse(id, title, content, title, content, language, status);
    }

    private static String normalizeLanguage(String lang) {
        if (lang == null || lang.isBlank()) return "ko";
        return switch (lang.strip().toLowerCase(Locale.ROOT).replace('_', '-')) {
            case "ko", "ko-kr" -> "ko";
            case "en", "en-us" -> "en";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Supported notice languages are ko and en.");
        };
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "공지를 찾을 수 없습니다.");
    }

    private static String sourceHash(String title, String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            hashPart(digest, title);
            hashPart(digest, content);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void hashPart(MessageDigest digest, String value) {
        byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes == null ? -1 : bytes.length).array());
        if (bytes != null) digest.update(bytes);
    }
}
