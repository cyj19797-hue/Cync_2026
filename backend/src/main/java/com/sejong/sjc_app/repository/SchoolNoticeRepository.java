package com.sejong.sjc_app.repository;

import com.sejong.sjc_app.domain.SchoolNotice;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SchoolNoticeRepository extends JpaRepository<SchoolNotice, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select notice from SchoolNotice notice where notice.id = :id")
    Optional<SchoolNotice> findByIdForTranslation(@Param("id") Long id);

    Optional<SchoolNotice> findByArticleNo(Long articleNo);
    List<SchoolNotice> findAllByOrderByIsNoticeDescPostedDateDesc();

    @Modifying
    @Transactional
    @Query("""
            update SchoolNotice notice
            set notice.content = :rawContent, notice.formattedContent = :formattedContent
            where notice.id = :id
              and (notice.content = :previousContent or (notice.content is null and :previousContent is null))
            """)
    int updateCrawledContent(@Param("id") Long id, @Param("previousContent") String previousContent,
                             @Param("rawContent") String rawContent, @Param("formattedContent") String formattedContent);

    @Modifying
    @Transactional
    @Query("""
            update SchoolNotice notice
            set notice.eventStartDate = :start, notice.eventEndDate = :end
            where notice.id = :id
            """)
    void updateEventDates(@Param("id") Long id, @Param("start") LocalDate start, @Param("end") LocalDate end);
}
