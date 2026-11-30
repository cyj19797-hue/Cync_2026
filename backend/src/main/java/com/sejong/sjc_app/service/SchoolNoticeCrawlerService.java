package com.sejong.sjc_app.service;

import com.sejong.sjc_app.domain.SchoolNotice;
import com.sejong.sjc_app.repository.SchoolNoticeRepository;
import lombok.RequiredArgsConstructor;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class SchoolNoticeCrawlerService {

    private final SchoolNoticeRepository schoolNoticeRepository;
    private final SejongPortalAuthService authService;
    private final SchoolNoticeBodyFormatter bodyFormatter;

    private static final String NOTICE_URL = "https://dept.sejong.ac.kr/cedpt/board/notice.do";

    public synchronized int crawlAndSave() throws Exception {
        CloseableHttpClient client = authService.buildClient();

        HttpGet request = new HttpGet(NOTICE_URL);
        String html = client.execute(request, response ->
                EntityUtils.toString(response.getEntity())
        );

        Document doc = Jsoup.parse(html, NOTICE_URL);
        Elements rows = doc.select("tbody tr");

        int savedCount = 0;

        for (Element row : rows) {
            Element titleLink = row.selectFirst(".b-td-title a");
            if (titleLink == null) continue;

            String articleNoStr = titleLink.attr("data-article-no");
            if (articleNoStr.isEmpty()) continue;

            Long articleNo = Long.parseLong(articleNoStr);

            if (schoolNoticeRepository.findByArticleNo(articleNo).isPresent()) {
                continue;
            }

            String title = titleLink.select("span").text().trim();
            String category = row.select("td").get(1).text().trim();
            boolean isNotice = row.select(".b-num-box .b-noti").size() > 0;
            String postedDate = row.select(".b-date").text().trim();
            String viewCountStr = row.select(".b-hit-box .b-hit").text().trim();
            Integer viewCount = viewCountStr.isEmpty() ? 0 : Integer.parseInt(viewCountStr);

            if (!isFromYearOrLater(postedDate, 2026)) {
                continue;
            }

            String href = titleLink.attr("href");
            String sourceUrl = NOTICE_URL + href;

            String content = extractContent(client, sourceUrl);

            SchoolNotice notice = SchoolNotice.builder()
                    .articleNo(articleNo)
                    .title(title)
                    .content(content)
                    .formattedContent(bodyFormatter.format(content))
                    .category(category)
                    .isNotice(isNotice)
                    .postedDate(postedDate)
                    .viewCount(viewCount)
                    .sourceUrl(sourceUrl)
                    .crawledAt(LocalDateTime.now())
                    .build();

            schoolNoticeRepository.save(notice);
            savedCount++;
        }

        return savedCount;
    }

    // postedDate("2026.05.19" 형식)의 연도가 기준 연도 이상인지 확인
    private boolean isFromYearOrLater(String postedDate, int minYear) {
        try {
            String yearStr = postedDate.split("\\.")[0].trim();
            int year = Integer.parseInt(yearStr);
            return year >= minYear;
        } catch (Exception e) {
            return true; // 형식 파싱 실패 시 일단 저장 (방어적으로)
        }
    }

    public synchronized int backfillContent() throws Exception {
        CloseableHttpClient client = authService.buildClient();

        List<SchoolNotice> notices = schoolNoticeRepository.findAll();
        int updatedCount = 0;

        for (SchoolNotice notice : notices) {
            String content = extractContent(client, notice.getSourceUrl());
            if (content == null || content.isBlank()) {
                continue;
            }
            boolean unchanged = Objects.equals(content, notice.getRawContent());
            // 예전 검증을 통과해 단어마다 줄이 바뀐 채 저장된 정리본은 다시 정리한다.
            boolean staleFormatted = notice.getFormattedContent() != null
                    && SchoolNoticeBodyFormatter.overSplit(content, notice.getFormattedContent());
            if (unchanged && notice.getFormattedContent() != null && !staleFormatted) {
                continue;
            }
            String formattedContent = bodyFormatter.format(content);
            if (!unchanged || formattedContent != null || staleFormatted) {
                updatedCount += schoolNoticeRepository.updateCrawledContent(
                        notice.getId(), notice.getRawContent(), content, formattedContent);
            }
        }

        return updatedCount;
    }

    private String extractContent(CloseableHttpClient client, String detailUrl) {
        try {
            HttpGet detailRequest = new HttpGet(detailUrl);
            String detailHtml = client.execute(detailRequest, response ->
                    EntityUtils.toString(response.getEntity())
            );

            Document detailDoc = Jsoup.parse(detailHtml, detailUrl);
            Element contentBox = detailDoc.selectFirst(".b-content-box .fr-view");

            if (contentBox == null) {
                return null;
            }

            return SchoolNoticeBodyExtractor.extract(contentBox);

        } catch (Exception e) {
            return null;
        }
    }

    @Scheduled(fixedRate = 10800000)
    public void scheduledCrawl() {
        try {
            int count = crawlAndSave();
            System.out.println("===== 자동 크롤링 완료: 새 공지 " + count + "개 =====");
        } catch (Exception e) {
            System.out.println("===== 자동 크롤링 실패: " + e.getMessage() + " =====");
        }
    }
}
