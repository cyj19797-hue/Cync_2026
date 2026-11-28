package com.sejong.sjc_app.service;

import com.sejong.sjc_app.domain.SchoolNotice;
import com.sejong.sjc_app.repository.SchoolNoticeRepository;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SchoolNoticeCrawlerServiceTest {
    private static final String SOURCE = "https://example.edu/notice";
    private static final String RAW = "1. 모집 안내 2. 접수 12월 1일";
    private static final String FORMATTED = "1. 모집 안내\n\n2. 접수 12월 1일";
    private static final String INDEX_HTML = """
            <table><tbody><tr><td>7</td><td>학사</td>
            <td class="b-td-title"><a data-article-no="7" href="?mode=view"><span>모집 공지</span></a></td>
            <td class="b-date">2026.11.27</td></tr></tbody></table>
            """;
    private static final String NOTICE_HTML =
            "<div class='b-content-box'><div class='fr-view'><p>" + RAW + "</p></div></div>";

    private final SchoolNoticeRepository repository = mock(SchoolNoticeRepository.class);
    private final SejongPortalAuthService auth = mock(SejongPortalAuthService.class);
    private final SchoolNoticeBodyFormatter formatter = mock(SchoolNoticeBodyFormatter.class);
    private final CloseableHttpClient http = mock(CloseableHttpClient.class);
    private final SchoolNoticeCrawlerService crawler = new SchoolNoticeCrawlerService(repository, auth, formatter);

    @Test
    void newNoticePersistsOriginalAndFormattedContent() throws Exception {
        serve(INDEX_HTML, NOTICE_HTML);
        when(formatter.format(RAW)).thenReturn(FORMATTED);

        assertEquals(1, crawler.crawlAndSave());

        ArgumentCaptor<SchoolNotice> stored = ArgumentCaptor.forClass(SchoolNotice.class);
        verify(repository).save(stored.capture());
        assertEquals(RAW, stored.getValue().getRawContent());
        assertEquals(FORMATTED, stored.getValue().getContent());
    }

    @Test
    void unavailableFormattingStillSavesRawContent() throws Exception {
        serve(INDEX_HTML, NOTICE_HTML);

        assertEquals(1, crawler.crawlAndSave());

        ArgumentCaptor<SchoolNotice> stored = ArgumentCaptor.forClass(SchoolNotice.class);
        verify(repository).save(stored.capture());
        assertEquals(RAW, stored.getValue().getContent());
        assertNull(stored.getValue().getFormattedContent());
    }

    @Test
    void scheduledCrawlSkipsPreviouslySavedArticles() throws Exception {
        serve(INDEX_HTML, NOTICE_HTML);
        when(repository.findByArticleNo(7L)).thenReturn(Optional.of(SchoolNotice.builder().id(1L).build()));

        assertEquals(0, crawler.crawlAndSave());
        verifyNoInteractions(formatter);
    }

    @Test
    void backfillReusesFormattingAndKeepsExistingContentOnFailedFetch() throws Exception {
        serve(NOTICE_HTML, "<html></html>");
        when(repository.findAll()).thenReturn(List.of(
                SchoolNotice.builder().id(1L).sourceUrl(SOURCE).content(RAW).formattedContent(FORMATTED).build(),
                SchoolNotice.builder().id(2L).sourceUrl(SOURCE).content(RAW).build()));

        assertEquals(0, crawler.backfillContent());
        verifyNoInteractions(formatter);
    }

    @Test
    void backfillReformatsStoredBodiesThatPutEveryWordOnItsOwnLine() throws Exception {
        serve(NOTICE_HTML, "<html></html>");
        String everyWordOnItsOwnLine = String.join("\n", RAW.split(" "));
        when(repository.findAll()).thenReturn(List.of(SchoolNotice.builder()
                .id(1L).sourceUrl(SOURCE).content(RAW).formattedContent(everyWordOnItsOwnLine).build()));
        when(formatter.format(RAW)).thenReturn(FORMATTED);
        when(repository.updateCrawledContent(1L, RAW, RAW, FORMATTED)).thenReturn(1);

        assertEquals(1, crawler.backfillContent());
    }

    private void serve(String first, String next) throws Exception {
        when(auth.buildClient()).thenReturn(http);
        when(http.execute(any(HttpGet.class), ArgumentMatchers.<HttpClientResponseHandler<String>>any()))
                .thenReturn(first, next);
    }
}
