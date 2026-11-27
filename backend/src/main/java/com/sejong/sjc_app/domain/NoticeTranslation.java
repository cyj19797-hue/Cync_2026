package com.sejong.sjc_app.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "notice_translation", uniqueConstraints = @UniqueConstraint(
        name = "uk_notice_translation_identity",
        columnNames = {"notice_type", "notice_id", "target_language"}
))
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeTranslation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notice_type", nullable = false, length = 16)
    private String noticeType;

    @Column(name = "notice_id", nullable = false)
    private Long noticeId;

    @Column(name = "target_language", nullable = false, length = 8)
    private String targetLanguage;

    @Column(name = "source_hash", nullable = false, length = 64)
    private String sourceHash;

    @Lob
    @Column(name = "translated_title")
    private String translatedTitle;

    @Lob
    @Column(name = "translated_content")
    private String translatedContent;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
