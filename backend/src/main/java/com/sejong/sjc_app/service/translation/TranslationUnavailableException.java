package com.sejong.sjc_app.service.translation;

/** Contains only a safe reason; never attach provider response bodies or API keys. */
public class TranslationUnavailableException extends RuntimeException {
    public TranslationUnavailableException(String message) {
        super(message);
    }
}
