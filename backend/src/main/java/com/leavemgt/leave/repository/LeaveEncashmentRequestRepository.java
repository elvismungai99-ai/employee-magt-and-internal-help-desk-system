package com.leavemgt.leave.repository;

import com.leavemgt.leave.entity.EncashmentStatus;
import com.leavemgt.leave.entity.LeaveEncashmentRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LeaveEncashmentRequestRepository extends JpaRepository<LeaveEncashmentRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM LeaveEncashmentRequest e WHERE e.id = :id")
    Optional<LeaveEncashmentRequest> findByIdWithLock(@Param("id") UUID id);

    List<LeaveEncashmentRequest> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<LeaveEncashmentRequest> findByStatusOrderByCreatedAtDesc(EncashmentStatus status);

    List<LeaveEncashmentRequest> findAllByOrderByCreatedAtDesc();

    long countByStatus(EncashmentStatus status);

    @org.springframework.data.jpa.repository.Query("SELECT COALESCE(SUM(e.daysRequested), 0) FROM LeaveEncashmentRequest e WHERE e.status = :status")
    java.math.BigDecimal sumDaysRequestedByStatus(@org.springframework.data.repository.query.Param("status") EncashmentStatus status);
}
