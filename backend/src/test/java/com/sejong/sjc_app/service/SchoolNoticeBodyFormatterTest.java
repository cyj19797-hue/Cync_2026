package com.sejong.sjc_app.service;

import com.sejong.sjc_app.service.translation.GeminiTextClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SchoolNoticeBodyFormatterTest {
    private final GeminiTextClient gemini = mock(GeminiTextClient.class);
    private final SchoolNoticeBodyFormatter formatter = new SchoolNoticeBodyFormatter(true, gemini);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final String original = "1. 모집 안내 2. 접수 12월 1일 https://example.edu/apply";

    @Test
    void acceptsParagraphAndLineBreakChanges() {
        String formatted = "1. 모집 안내\n\n2. 접수 12월 1일\nhttps://example.edu/apply";
        when(gemini.generate(anyString(), anyString(), anyMap()))
                .thenReturn(mapper.writeValueAsString(Map.of("content", formatted)));

        assertEquals(formatted, formatter.format(original));
    }

    @Test
    void rejectsChangedDatesAndSplitUrls() {
        when(gemini.generate(anyString(), anyString(), anyMap()))
                .thenReturn(mapper.writeValueAsString(Map.of("content", original.replace("12월", "11월"))))
                .thenReturn(mapper.writeValueAsString(Map.of("content", original.replace("/apply", "\n/apply"))));

        assertNull(formatter.format(original));
        assertNull(formatter.format(original));
    }

    @Test
    void rejectsOneWordPerLineOutput() {
        String everyWordOnItsOwnLine = String.join("\n", original.split(" "));
        when(gemini.generate(anyString(), anyString(), anyMap()))
                .thenReturn(mapper.writeValueAsString(Map.of("content", everyWordOnItsOwnLine)));

        assertNull(formatter.format(original));
    }

    @Test
    void keepsAlreadyShortLinedBodiesUnchanged() {
        String table = "연번\n기업명\n소재지\n1\n디무브\n서초구\n2\n태조엔지니어링\n송파구";
        when(gemini.generate(anyString(), anyString(), anyMap()))
                .thenReturn(mapper.writeValueAsString(Map.of("content", table)));

        assertEquals(table, formatter.format(table));
    }

    @Test
    void malformedOutputOrProviderFailureLeavesOriginalInUse() {
        when(gemini.generate(anyString(), anyString(), anyMap()))
                .thenReturn("{}")
                .thenThrow(new IllegalStateException("provider unavailable"));

        assertNull(formatter.format(original));
        assertNull(formatter.format(original));
    }

    @Test
    void skipsDisabledAndEmptyContent() {
        assertNull(new SchoolNoticeBodyFormatter(false, gemini).format(original));
        assertNull(formatter.format(null));
        assertNull(formatter.format(" \n\t"));
        verifyNoInteractions(gemini);
    }
}
