package com.sejong.sjc_app;

import com.sejong.sjc_app.domain.SchoolNotice;
import com.sejong.sjc_app.repository.SchoolNoticeRepository;
import com.sejong.sjc_app.service.AcademicScheduleCrawlerService;
import com.sejong.sjc_app.service.SchoolNoticeCrawlerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:context_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
		"spring.datasource.driver-class-name=org.h2.Driver",
		"spring.datasource.username=sa",
		"spring.datasource.password=",
		"spring.jpa.hibernate.ddl-auto=create-drop",
		"spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
		"jwt.secret=cync-test-only-key-0123456789abcdef0123456789abcdef",
		"jwt.expiration=3600000",
		"azure.storage.connection-string=UseDevelopmentStorage=true",
		"azure.storage.container-name=test",
		"cync.translation.enabled=false"
})
class SjcAppApplicationTests {
	@Autowired
	private MockMvc mvc;

	@Autowired
	private SchoolNoticeRepository schoolNotices;

	@MockitoBean
	private SchoolNoticeCrawlerService schoolNoticeCrawlerService;
	@MockitoBean
	private AcademicScheduleCrawlerService academicScheduleCrawlerService;

	@Test
	void contextLoads() {
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/notices/school/1", "/api/notices/council/1", "/api/app-notices/1"})
	void translationRequiresLogin(String path) throws Exception {
		mvc.perform(get(path).param("lang", "en")).andExpect(status().isForbidden());
	}

	@Test
	@WithMockUser
	void signedInStudentCanRequestTranslation() throws Exception {
		mvc.perform(get("/api/notices/council/123").param("lang", "en")).andExpect(status().isNotFound());
	}

	@Test
	void manualCrawlRequiresAnAdmin() throws Exception {
		mvc.perform(post("/api/notices/school/crawl")).andExpect(status().isForbidden());
	}

	@Test
	@WithMockUser(roles = "ADMIN")
	void eventDateEditKeepsTheRawAndFormattedBodies() throws Exception {
		String raw = "접수 안내 12월 1일까지 신청";
		String formatted = "접수 안내\n\n12월 1일까지 신청";
		SchoolNotice notice = schoolNotices.save(SchoolNotice.builder().articleNo(123L).title("접수").build());
		try {
			assertEquals(1, schoolNotices.updateCrawledContent(notice.getId(), null, raw, formatted));
			assertEquals(0, schoolNotices.updateCrawledContent(notice.getId(), null, "stale text", null));
			mvc.perform(put("/api/notices/school/{id}/event-date", notice.getId()).param("eventStartDate", "2026-12-01"))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.eventStartDate").value("2026-12-01"))
					.andExpect(jsonPath("$.content").value(formatted))
					.andExpect(jsonPath("$.rawContent").doesNotExist())
					.andExpect(jsonPath("$.formattedContent").doesNotExist());
			assertEquals(raw, schoolNotices.findById(notice.getId()).orElseThrow().getRawContent());
		} finally {
			schoolNotices.deleteById(notice.getId());
		}
	}

}
