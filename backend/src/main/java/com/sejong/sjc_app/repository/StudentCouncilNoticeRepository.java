package com.sejong.sjc_app.repository;

import com.sejong.sjc_app.domain.StudentCouncilNotice;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface StudentCouncilNoticeRepository extends JpaRepository<StudentCouncilNotice, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select notice from StudentCouncilNotice notice where notice.id = :id")
    Optional<StudentCouncilNotice> findByIdForTranslation(@Param("id") Long id);
}
