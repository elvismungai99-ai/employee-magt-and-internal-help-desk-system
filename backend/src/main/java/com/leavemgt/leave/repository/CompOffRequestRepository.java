package com.leavemgt.leave.repository;

import com.leavemgt.leave.entity.CompOffRequest;
import com.leavemgt.leave.entity.CompOffStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CompOffRequestRepository extends JpaRepository<CompOffRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CompOffRequest c WHERE c.id = :id")
    Optional<CompOffRequest> findByIdWithLock(@Param("id") UUID id);

    List<CompOffRequest> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<CompOffRequest> findByStatusOrderByCreatedAtDesc(CompOffStatus status);

    List<CompOffRequest> findByStatusAndUserIdInOrderByCreatedAtDesc(CompOffStatus status, Collection<UUID> userIds);

    List<CompOffRequest> findAllByOrderByCreatedAtDesc();

    long countByStatus(CompOffStatus status);

    boolean existsByUserIdAndWorkedDateAndStatusIn(UUID userId, LocalDate workedDate, Collection<CompOffStatus> statuses);
}
