package com.sejong.sjc_app.repository;

import com.sejong.sjc_app.domain.NoticeTranslation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface NoticeTranslationRepository extends JpaRepository<NoticeTranslation, Long> {
    Optional<NoticeTranslation> findByNoticeTypeAndNoticeIdAndTargetLanguage(
            String noticeType, Long noticeId, String targetLanguage);
}
