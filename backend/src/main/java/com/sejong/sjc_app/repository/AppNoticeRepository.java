package com.sejong.sjc_app.repository;

import com.sejong.sjc_app.domain.AppNotice;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AppNoticeRepository extends JpaRepository<AppNotice, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select notice from AppNotice notice where notice.id = :id")
    Optional<AppNotice> findByIdForTranslation(@Param("id") Long id);

    List<AppNotice> findByIsPopupTrue();
    List<AppNotice> findAllByOrderByCreatedAtDesc();
}
