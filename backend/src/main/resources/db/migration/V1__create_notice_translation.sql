-- MySQL: run before deploying the notice-detail translation cache.
-- Original notice tables retain only their original Korean content.
-- Notice identity is polymorphic, so source existence is checked by the service.
CREATE TABLE IF NOT EXISTS notice_translation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    notice_type VARCHAR(16) NOT NULL,
    notice_id BIGINT NOT NULL,
    target_language VARCHAR(8) NOT NULL,
    source_hash VARCHAR(64) NOT NULL,
    translated_title LONGTEXT NULL,
    translated_content LONGTEXT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_notice_translation_identity
        UNIQUE (notice_type, notice_id, target_language)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
