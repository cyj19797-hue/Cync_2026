package com.sejong.sjc_app.service.translation;

public interface NoticeTranslationClient {
    Translation translate(String title, String content, String targetLanguage);

    record Translation(String title, String content) {}
}
