package com.sejong.sjc_app.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SchoolNoticeBodyExtractorTest {
    private static String extract(String html) {
        Element box = Jsoup.parse("<div class='fr-view'>" + html + "</div>").selectFirst(".fr-view");
        return SchoolNoticeBodyExtractor.extract(box);
    }

    @Test
    void keepsTextOutsideBlockTags() {
        assertEquals("직접 텍스트\n문단\n굵게 끝",
                extract("직접 텍스트<p>문단</p><span>굵게</span> 끝"));
    }

    @Test
    void brAndParagraphsBecomeLines() {
        assertEquals("첫줄\n둘째줄\n\n셋째", extract("<p>첫줄<br>둘째줄</p><p></p><p>셋째</p>"));
    }

    @Test
    void tableRowsBecomeOneLineWithSeparators() {
        String html = "<p>안내</p><table><thead><tr><th>구분</th><th>일정</th></tr></thead>"
                + "<tbody><tr><td>접수</td><td>12월 1일</td></tr><tr><td>발표</td><td><p>12월 5일</p></td></tr></tbody></table><p>끝</p>";
        assertEquals("안내\n구분 | 일정\n접수 | 12월 1일\n발표 | 12월 5일\n끝", extract(html));
    }

    @Test
    void emptyCellsKeepColumnsAndNestedListsStayReadable() {
        assertEquals("a | | c",
                extract("<table><tr><td>a</td><td> </td><td>c</td></tr></table>"));
        assertEquals("항목1\n항목2", extract("<ul><li>항목1</li><li>항목2</li></ul>"));
    }
}
