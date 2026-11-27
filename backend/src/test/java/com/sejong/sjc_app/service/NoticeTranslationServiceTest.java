package com.sejong.sjc_app.service;

import com.sejong.sjc_app.controller.AppNoticeController;
import com.sejong.sjc_app.controller.SchoolNoticeController;
import com.sejong.sjc_app.controller.StudentCouncilNoticeController;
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
import com.sejong.sjc_app.service.translation.NoticeTranslationClient.Translation;
import com.sejong.sjc_app.service.translation.TranslationUnavailableException;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real H2 persistence and transaction boundaries, without application secrets or network calls. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = NoticeTranslationServiceTest.JpaTestConfiguration.class)
class NoticeTranslationServiceTest {

    @Autowired private NoticeTranslationService service;
    @Autowired private NoticeTranslationClient client;
    @Autowired private SchoolNoticeRepository schoolNotices;
    @Autowired private StudentCouncilNoticeRepository councilNotices;
    @Autowired private AppNoticeRepository appNotices;
    @Autowired private NoticeTranslationRepository translations;
    @Autowired private DataSource dataSource;

    private JdbcTemplate jdbc;
    private MockMvc mvc;

    @BeforeEach
    void prepareCommittedDatabase() {
        // Tests intentionally have no surrounding transaction: every service call commits its cache.
        translations.deleteAll();
        schoolNotices.deleteAll();
        councilNotices.deleteAll();
        appNotices.deleteAll();
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("alter table school_notice alter column id restart with 1");
        jdbc.execute("alter table student_council_notice alter column id restart with 1");
        jdbc.execute("alter table app_notice alter column id restart with 1");
        reset(client);
        mvc = MockMvcBuilders.standaloneSetup(
                new SchoolNoticeController(schoolNotices, mock(SchoolNoticeCrawlerService.class), service),
                new StudentCouncilNoticeController(councilNotices, mock(AzureBlobStorageService.class), service),
                new AppNoticeController(appNotices, service)).build();
    }

    @Test
    void englishDetailIsPersistedAndReusedAcrossCommittedRequests() {
        SchoolNotice notice = school("장학금 신청", "10월 20일까지 신청하세요.");
        when(client.translate(notice.getTitle(), notice.getContent(), "en"))
                .thenReturn(new Translation("Scholarship application", "Apply by October 20."));

        NoticeDetailResponse first = service.getSchoolNotice(notice.getId(), "en-US");
        NoticeDetailResponse second = service.getSchoolNotice(notice.getId(), "en");

        assertThat(first).isEqualTo(second);
        assertThat(first.title()).isEqualTo("Scholarship application");
        assertThat(first.content()).isEqualTo("Apply by October 20.");
        assertThat(first.originalTitle()).isEqualTo(notice.getTitle());
        assertThat(first.originalContent()).isEqualTo(notice.getContent());
        assertThat(first.language()).isEqualTo("en");
        assertThat(first.translationStatus()).isEqualTo("TRANSLATED");
        NoticeTranslation stored = translations.findByNoticeTypeAndNoticeIdAndTargetLanguage(
                "SCHOOL", notice.getId(), "en").orElseThrow();
        assertThat(stored.getTranslatedTitle()).isEqualTo(first.title());
        assertThat(stored.getTranslatedContent()).isEqualTo(first.content());
        assertThat(stored.getSourceHash()).isNotBlank();
        // A fresh repository transaction plus raw SQL proves this is a DB cache, not service memory.
        assertThat(jdbc.queryForObject("select count(*) from notice_translation", Long.class)).isEqualTo(1L);
        verify(client, times(1)).translate(notice.getTitle(), notice.getContent(), "en");
    }

    @Test
    void koreanAndDefaultDetailsNeverInvokeTranslation() {
        SchoolNotice school = school("학과 공지", "<p>원문 그대로</p>");
        StudentCouncilNotice council = council("학생회 공지", "학생회 원문");
        AppNotice app = app("앱 점검", "점검 원문");

        assertOriginal(service.getSchoolNotice(school.getId(), null), school.getTitle(), school.getContent());
        assertOriginal(service.getSchoolNotice(school.getId(), "ko-KR"), school.getTitle(), school.getContent());
        assertOriginal(service.getCouncilNotice(council.getId(), "ko"), council.getTitle(), council.getContent());
        assertOriginal(service.getAppNotice(app.getId(), "KO_kr"), app.getTitle(), app.getContent());
        assertThat(translations.count()).isZero();
        verifyNoInteractions(client);
    }

    @Test
    void changesToEitherTitleOrBodyInvalidateTheCachedTranslation() {
        SchoolNotice notice = school("첫 제목", "첫 본문");
        when(client.translate(anyString(), anyString(), anyString())).thenAnswer(invocation ->
                new Translation("English: " + invocation.getArgument(0), "English: " + invocation.getArgument(1)));

        service.getSchoolNotice(notice.getId(), "en");
        String firstHash = cachedSchool(notice.getId()).getSourceHash();
        jdbc.update("update school_notice set title = ? where id = ?", "수정 제목", notice.getId());
        NoticeDetailResponse changedTitle = service.getSchoolNotice(notice.getId(), "en");
        String secondHash = cachedSchool(notice.getId()).getSourceHash();
        jdbc.update("update school_notice set content = ? where id = ?", "수정 본문", notice.getId());
        NoticeDetailResponse changedBody = service.getSchoolNotice(notice.getId(), "en");

        assertThat(changedTitle.title()).isEqualTo("English: 수정 제목");
        assertThat(changedTitle.originalTitle()).isEqualTo("수정 제목");
        assertThat(changedBody.content()).isEqualTo("English: 수정 본문");
        assertThat(changedBody.originalContent()).isEqualTo("수정 본문");
        assertThat(secondHash).isNotEqualTo(firstHash);
        assertThat(cachedSchool(notice.getId()).getSourceHash()).isNotEqualTo(secondHash);
        assertThat(translations.count()).isEqualTo(1L);
        verify(client, times(3)).translate(anyString(), anyString(), anyString());
    }

    @Test
    void identicalIdsAcrossNoticeTypesHaveIndependentCachedTranslations() {
        SchoolNotice school = school("학교", "학교 본문");
        StudentCouncilNotice council = council("학생회", "학생회 본문");
        AppNotice app = app("앱", "앱 본문");
        assertThat(school.getId()).isEqualTo(council.getId()).isEqualTo(app.getId());
        when(client.translate(anyString(), anyString(), anyString())).thenAnswer(invocation ->
                new Translation("Translated " + invocation.getArgument(0), "Translated " + invocation.getArgument(1)));

        assertThat(service.getSchoolNotice(school.getId(), "en").title()).isEqualTo("Translated 학교");
        assertThat(service.getCouncilNotice(council.getId(), "en").title()).isEqualTo("Translated 학생회");
        assertThat(service.getAppNotice(app.getId(), "en").title()).isEqualTo("Translated 앱");
        service.getSchoolNotice(school.getId(), "en");
        service.getCouncilNotice(council.getId(), "en");
        service.getAppNotice(app.getId(), "en");

        assertThat(translations.count()).isEqualTo(3L);
        assertThat(translations.findByNoticeTypeAndNoticeIdAndTargetLanguage("SCHOOL", school.getId(), "en")).isPresent();
        assertThat(translations.findByNoticeTypeAndNoticeIdAndTargetLanguage("COUNCIL", council.getId(), "en")).isPresent();
        assertThat(translations.findByNoticeTypeAndNoticeIdAndTargetLanguage("APP", app.getId(), "en")).isPresent();
        verify(client, times(3)).translate(anyString(), anyString(), anyString());
    }

    @Test
    void unavailableTranslationReturnsOriginalAndRetriesOnNextRequest() {
        AppNotice notice = app("점검 안내", "오늘은 점검입니다.");
        when(client.translate(notice.getTitle(), notice.getContent(), "en"))
                .thenThrow(new TranslationUnavailableException("Temporary provider failure"))
                .thenReturn(new Translation("Maintenance", "Maintenance is today."));

        NoticeDetailResponse failure = service.getAppNotice(notice.getId(), "en");
        assertThat(failure.translationStatus()).isEqualTo("UNAVAILABLE");
        assertThat(failure.language()).isEqualTo("en");
        assertThat(failure.title()).isEqualTo(notice.getTitle());
        assertThat(failure.content()).isEqualTo(notice.getContent());
        assertThat(failure.originalContent()).isEqualTo(notice.getContent());
        assertThat(translations.count()).isZero();

        assertThat(service.getAppNotice(notice.getId(), "en").translationStatus()).isEqualTo("TRANSLATED");
        assertThat(translations.count()).isEqualTo(1L);
        verify(client, times(2)).translate(notice.getTitle(), notice.getContent(), "en");
    }

    @Test
    void concurrentRequestsWaitForTheSameCommittedCacheInsteadOfCallingAiTwice() throws Exception {
        SchoolNotice notice = school("동시 요청", "중복 비용을 방지합니다.");
        CountDownLatch firstTranslationStarted = new CountDownLatch(1);
        CountDownLatch secondRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseTranslation = new CountDownLatch(1);
        when(client.translate(notice.getTitle(), notice.getContent(), "en")).thenAnswer(invocation -> {
            firstTranslationStarted.countDown();
            if (!releaseTranslation.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Test did not release the translation client");
            }
            return new Translation("Concurrent request", "Prevent duplicate costs.");
        });
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<NoticeDetailResponse> first = executor.submit(() -> service.getSchoolNotice(notice.getId(), "en"));
            assertThat(firstTranslationStarted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<NoticeDetailResponse> second = executor.submit(() -> {
                secondRequestStarted.countDown();
                return service.getSchoolNotice(notice.getId(), "en");
            });
            assertThat(secondRequestStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThrows(TimeoutException.class, () -> second.get(200, TimeUnit.MILLISECONDS));
            releaseTranslation.countDown();

            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(second.get(5, TimeUnit.SECONDS));
            assertThat(translations.count()).isEqualTo(1L);
            verify(client, times(1)).translate(notice.getTitle(), notice.getContent(), "en");
        } finally {
            releaseTranslation.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void unsupportedLanguageAndMissingNoticesDoNotCallAi() {
        SchoolNotice school = school("학교 공지", "본문");
        assertThatThrownBy(() -> service.getSchoolNotice(school.getId(), "ja"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.getSchoolNotice(999L, "en"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.getCouncilNotice(999L, "en"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.getAppNotice(999L, "ko"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(client);
    }

    @Test
    void emptyBodyReturnsOriginalWithoutSpendingAnAiCall() {
        SchoolNotice empty = school("아직 본문이 없는 공지", "");
        assertThat(service.getSchoolNotice(empty.getId(), "en").translationStatus()).isEqualTo("ORIGINAL");
        assertThat(translations.count()).isZero();
        verifyNoInteractions(client);
    }

    @Test
    void detailHttpEndpointsExposeTheDtoAndNormalizeLanguages() throws Exception {
        SchoolNotice school = school("학교 제목", "학교 본문");
        StudentCouncilNotice council = council("학생회 제목", "학생회 본문");
        AppNotice app = app("앱 제목", "앱 본문");
        when(client.translate(anyString(), anyString(), anyString()))
                .thenReturn(new Translation("English title", "English body"));

        mvc.perform(get("/api/notices/school/{id}", school.getId()).param("lang", "en-US"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(school.getId().intValue()))
                .andExpect(jsonPath("$.title").value("English title"))
                .andExpect(jsonPath("$.content").value("English body"))
                .andExpect(jsonPath("$.originalTitle").value("학교 제목"))
                .andExpect(jsonPath("$.originalContent").value("학교 본문"))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.translationStatus").value("TRANSLATED"));
        mvc.perform(get("/api/notices/council/{id}", council.getId()).param("lang", "ko-KR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translationStatus").value("ORIGINAL"))
                .andExpect(jsonPath("$.language").value("ko"));
        mvc.perform(get("/api/app-notices/{id}", app.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("앱 제목"))
                .andExpect(jsonPath("$.translationStatus").value("ORIGINAL"));
        verify(client, times(1)).translate(anyString(), anyString(), anyString());
    }

    @Test
    void councilDetailWithoutLangPreservesLegacyImageAndAuthorFields() throws Exception {
        StudentCouncilNotice notice = council("학생회 제목", "본문");
        mvc.perform(get("/api/notices/council/{id}", notice.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrl").value("https://example.test/banner.png"))
                .andExpect(jsonPath("$.authorId").value("test-council"))
                .andExpect(jsonPath("$.authorName").value("학생회"))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.translationStatus").doesNotExist());
        verifyNoInteractions(client);
    }

    @Test
    void listAndPopupEndpointsNeverTranslateEvenWhenLangIsSupplied() throws Exception {
        school("학교 제목", "본문");
        council("학생회 제목", "본문");
        app("앱 제목", "본문");
        for (String path : new String[]{"/api/notices/school", "/api/notices/council", "/api/app-notices", "/api/app-notices/popup"}) {
            mvc.perform(get(path).param("lang", "en"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].content").value("본문"))
                    .andExpect(jsonPath("$[0].translationStatus").doesNotExist());
        }
        assertThat(translations.count()).isZero();
        verifyNoInteractions(client);
    }

    @Test
    void detailHttpReturns400ForUnsupportedLanguageAnd404ForMissingIds() throws Exception {
        SchoolNotice school = school("학교 제목", "본문");
        StudentCouncilNotice council = council("학생회 제목", "본문");
        AppNotice app = app("앱 제목", "본문");
        for (String path : new String[]{
                "/api/notices/school/" + school.getId(),
                "/api/notices/council/" + council.getId(),
                "/api/app-notices/" + app.getId()}) {
            mvc.perform(get(path).param("lang", "fr")).andExpect(status().isBadRequest());
        }
        for (String path : new String[]{"/api/notices/school/999", "/api/notices/council/999", "/api/app-notices/999"}) {
            mvc.perform(get(path).param("lang", "en")).andExpect(status().isNotFound());
        }
        verifyNoInteractions(client);
    }

    private NoticeTranslation cachedSchool(Long id) {
        return translations.findByNoticeTypeAndNoticeIdAndTargetLanguage("SCHOOL", id, "en").orElseThrow();
    }

    private SchoolNotice school(String title, String content) {
        return schoolNotices.saveAndFlush(SchoolNotice.builder()
                .title(title).content(content).category("학사").postedDate("2026-10-12")
                .crawledAt(LocalDateTime.of(2026, 10, 12, 9, 0)).build());
    }

    private StudentCouncilNotice council(String title, String content) {
        return councilNotices.saveAndFlush(StudentCouncilNotice.builder()
                .title(title).content(content).authorId("test-council").authorName("학생회")
                .imageUrl("https://example.test/banner.png")
                .createdAt(LocalDateTime.of(2026, 10, 12, 9, 0)).build());
    }

    private AppNotice app(String title, String content) {
        return appNotices.saveAndFlush(AppNotice.builder()
                .title(title).content(content).authorId("test-admin").isPopup(true)
                .createdAt(LocalDateTime.of(2026, 10, 12, 9, 0)).build());
    }

    private static void assertOriginal(NoticeDetailResponse detail, String title, String content) {
        assertThat(detail.title()).isEqualTo(title);
        assertThat(detail.content()).isEqualTo(content);
        assertThat(detail.originalTitle()).isEqualTo(title);
        assertThat(detail.originalContent()).isEqualTo(content);
        assertThat(detail.language()).isEqualTo("ko");
        assertThat(detail.translationStatus()).isEqualTo("ORIGINAL");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(
            basePackageClasses = SchoolNoticeRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {
                    SchoolNoticeRepository.class, StudentCouncilNoticeRepository.class,
                    AppNoticeRepository.class, NoticeTranslationRepository.class}))
    @Import(NoticeTranslationService.class)
    static class JpaTestConfiguration {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(
                    "jdbc:h2:mem:notice-translation-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
                    "sa", "");
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setManagedTypes(PersistenceManagedTypes.of(
                    SchoolNotice.class.getName(), StudentCouncilNotice.class.getName(),
                    AppNotice.class.getName(), NoticeTranslation.class.getName()));
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
            return new JpaTransactionManager(entityManagerFactory);
        }

        @Bean
        NoticeTranslationClient noticeTranslationClient() {
            return mock(NoticeTranslationClient.class);
        }
    }
}
