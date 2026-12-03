package com.leavemgt.leave.service;

import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.leave.dto.EncashmentDecisionRequest;
import com.leavemgt.leave.dto.LeaveEncashmentResponse;
import com.leavemgt.leave.dto.SubmitEncashmentRequest;
import com.leavemgt.leave.entity.*;
import com.leavemgt.leave.repository.BalanceTransactionRepository;
import com.leavemgt.leave.repository.LeaveBalanceRepository;
import com.leavemgt.leave.repository.LeaveEncashmentRequestRepository;
import com.leavemgt.leave.repository.LeaveTypeRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Slf4j
public class LeaveEncashmentService {

    private final LeaveEncashmentRequestRepository encashmentRepository;
    private final LeaveBalanceRepository balanceRepository;
    private final LeaveTypeRepository typeRepository;
    private final BalanceTransactionRepository transactionRepository;
    private final UserRepository userRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

    public LeaveEncashmentService(LeaveEncashmentRequestRepository encashmentRepository,
                                  LeaveBalanceRepository balanceRepository,
                                  LeaveTypeRepository typeRepository,
                                  BalanceTransactionRepository transactionRepository,
                                  UserRepository userRepository) {
        this.encashmentRepository = encashmentRepository;
        this.balanceRepository = balanceRepository;
        this.typeRepository = typeRepository;
        this.transactionRepository = transactionRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public LeaveEncashmentResponse submitRequest(SubmitEncashmentRequest request, UUID employeeId) {
        User employee = userRepository.findById(employeeId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found with ID: " + employeeId));

        if (!"ACTIVE".equalsIgnoreCase(employee.getStatus())) {
            throw new IllegalArgumentException("Inactive employees cannot submit leave encashment requests");
        }

        LeaveType leaveType = typeRepository.findById(request.getLeaveTypeId())
                .orElseThrow(() -> new IllegalArgumentException("Leave type not found with ID: " + request.getLeaveTypeId()));

        if (!Boolean.TRUE.equals(leaveType.getIsActive())) {
            throw new IllegalArgumentException("Leave type is inactive");
        }

        if (!Boolean.TRUE.equals(leaveType.getIsEncashable())) {
            throw new IllegalArgumentException("Leave type '" + leaveType.getName() + "' is not eligible for cash encashment");
        }

        BigDecimal days = request.getDaysRequested();
        if (days == null || days.compareTo(new BigDecimal("0.50")) < 0) {
            throw new IllegalArgumentException("Minimum leave encashment request is 0.5 days");
        }

        int currentYear = LocalDate.now().getYear();
        LeaveBalance balance = balanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                employeeId, leaveType.getId(), currentYear)
                .orElseThrow(() -> new IllegalArgumentException("No leave balance found for " + leaveType.getName() + " in year " + currentYear));

        BigDecimal availableDays = balance.getAvailableDays();
        if (days.compareTo(availableDays) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Insufficient available balance for encashment. Requested: %s days, Available: %s days",
                    days, availableDays));
        }

        // Reserve requested days immediately so concurrent/multiple pending requests cannot overdraw balance
        BigDecimal currentPending = balance.getPendingDays() != null ? balance.getPendingDays() : BigDecimal.ZERO;
        balance.setPendingDays(currentPending.add(days));
        balanceRepository.save(balance);

        LeaveEncashmentRequest encashment = LeaveEncashmentRequest.builder()
                .user(employee)
                .leaveType(leaveType)
                .daysRequested(days)
                .year(currentYear)
                .reason(request.getReason())
                .status(EncashmentStatus.PENDING)
                .build();

        LeaveEncashmentRequest saved = encashmentRepository.save(encashment);
        if (auditLogService != null) {
            auditLogService.log(employee.getId(), employee.getEmail(), "ENCASHMENT_SUBMITTED", "LEAVE_ENCASHMENT",
                    saved.getId().toString(), "Submitted encashment request for " + days + " days of " + leaveType.getName(), null);
        }
        log.info("Leave encashment request submitted by {} for {} days of {}",
                employee.getEmail(), days, leaveType.getName());
        return mapToResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<LeaveEncashmentResponse> getMyRequests(UUID employeeId) {
        return encashmentRepository.findByUserIdOrderByCreatedAtDesc(employeeId).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<LeaveEncashmentResponse> getPendingRequests(UUID callerId) {
        return encashmentRepository.findByStatusOrderByCreatedAtDesc(EncashmentStatus.PENDING).stream()
                .filter(req -> callerId == null || !req.getUser().getId().equals(callerId))
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<LeaveEncashmentResponse> getPendingRequests() {
        return getPendingRequests(null);
    }

    @Transactional(readOnly = true)
    public List<LeaveEncashmentResponse> getAllRequests() {
        return encashmentRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public LeaveEncashmentResponse approveRequest(UUID encashmentId, EncashmentDecisionRequest decision, UUID callerId, boolean isHrAdmin) {
        if (!isHrAdmin) {
            throw new AccessDeniedException("Only HR Administrators are authorized to approve leave encashment requests");
        }

        LeaveEncashmentRequest encashment = encashmentRepository.findByIdWithLock(encashmentId)
                .orElseThrow(() -> new IllegalArgumentException("Encashment request not found with ID: " + encashmentId));

        if (encashment.getUser().getId().equals(callerId)) {
            throw new AccessDeniedException("Self-approval of your own leave encashment payout is not permitted");
        }

        if (encashment.getStatus() != EncashmentStatus.PENDING) {
            throw new IllegalStateException("Encashment request is already " + encashment.getStatus());
        }

        User hrAdmin = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("HR Admin user not found: " + callerId));

        LeaveBalance balance = balanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                encashment.getUser().getId(), encashment.getLeaveType().getId(), encashment.getYear())
                .orElseThrow(() -> new IllegalStateException("Leave balance record not found for encashment processing"));

        BigDecimal requestedDays = encashment.getDaysRequested();
        BigDecimal currentPending = balance.getPendingDays() != null ? balance.getPendingDays() : BigDecimal.ZERO;
        BigDecimal newPending = currentPending.subtract(requestedDays);
        if (newPending.compareTo(BigDecimal.ZERO) < 0) {
            newPending = BigDecimal.ZERO;
        }
        balance.setPendingDays(newPending);

        BigDecimal currentUsed = balance.getUsedDays() != null ? balance.getUsedDays() : BigDecimal.ZERO;
        BigDecimal newUsed = currentUsed.add(requestedDays);
        if (newUsed.compareTo(balance.getTotalPoolDays()) > 0) {
            throw new IllegalStateException(String.format(
                    "Cannot approve encashment: Remaining balance (%s) is insufficient for requested encashment days (%s)",
                    balance.getTotalPoolDays().subtract(currentUsed), requestedDays));
        }

        // Deduct from balance
        balance.setUsedDays(newUsed);
        balanceRepository.save(balance);

        // Record balance transaction
        String comment = decision != null ? decision.getComments() : null;
        BalanceTransaction tx = BalanceTransaction.builder()
                .leaveBalance(balance)
                .transactionType(TransactionType.ENCASHMENT)
                .amountDays(requestedDays)
                .description("Leave encashment payout approved by " + hrAdmin.getEmail() +
                        (comment != null && !comment.isBlank() ? " - " + comment : ""))
                .createdBy(hrAdmin)
                .build();
        transactionRepository.save(tx);

        // Update encashment request
        encashment.setStatus(EncashmentStatus.APPROVED);
        encashment.setApprovedBy(hrAdmin);
        encashment.setActionedAt(OffsetDateTime.now());
        encashment.setComments(comment);
        LeaveEncashmentRequest updated = encashmentRepository.save(encashment);

        if (auditLogService != null) {
            auditLogService.log(hrAdmin.getId(), hrAdmin.getEmail(), "ENCASHMENT_APPROVED", "LEAVE_ENCASHMENT",
                    updated.getId().toString(),
                    String.format("Approved leave encashment (%s days) for %s", requestedDays, encashment.getUser().getEmail()), null);
        }

        log.info("Encashment request {} APPROVED by {} for employee {} ({} days deducted)",
                encashmentId, hrAdmin.getEmail(), encashment.getUser().getEmail(), requestedDays);
        return mapToResponse(updated);
    }

    @Transactional
    public LeaveEncashmentResponse rejectRequest(UUID encashmentId, EncashmentDecisionRequest decision, UUID callerId, boolean isHrAdmin) {
        if (!isHrAdmin) {
            throw new AccessDeniedException("Only HR Administrators are authorized to reject leave encashment requests");
        }

        LeaveEncashmentRequest encashment = encashmentRepository.findByIdWithLock(encashmentId)
                .orElseThrow(() -> new IllegalArgumentException("Encashment request not found with ID: " + encashmentId));

        if (encashment.getUser().getId().equals(callerId)) {
            throw new AccessDeniedException("Self-rejection of your own leave encashment request is not permitted");
        }

        if (encashment.getStatus() != EncashmentStatus.PENDING) {
            throw new IllegalStateException("Encashment request is already " + encashment.getStatus());
        }

        User hrAdmin = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("HR Admin user not found: " + callerId));

        // Release pending hold placed at submission
        balanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                encashment.getUser().getId(), encashment.getLeaveType().getId(), encashment.getYear())
                .ifPresent(balance -> {
                    BigDecimal currentPending = balance.getPendingDays() != null ? balance.getPendingDays() : BigDecimal.ZERO;
                    BigDecimal newPending = currentPending.subtract(encashment.getDaysRequested());
                    if (newPending.compareTo(BigDecimal.ZERO) < 0) {
                        newPending = BigDecimal.ZERO;
                    }
                    balance.setPendingDays(newPending);
                    balanceRepository.save(balance);
                });

        String comment = decision != null ? decision.getComments() : null;
        encashment.setStatus(EncashmentStatus.REJECTED);
        encashment.setApprovedBy(hrAdmin);
        encashment.setActionedAt(OffsetDateTime.now());
        encashment.setComments(comment);
        LeaveEncashmentRequest updated = encashmentRepository.save(encashment);

        if (auditLogService != null) {
            auditLogService.log(hrAdmin.getId(), hrAdmin.getEmail(), "ENCASHMENT_REJECTED", "LEAVE_ENCASHMENT",
                    updated.getId().toString(),
                    "Rejected leave encashment for " + encashment.getUser().getEmail() + (comment != null ? ": " + comment : ""), null);
        }

        log.info("Encashment request {} REJECTED by {} for employee {}",
                encashmentId, hrAdmin.getEmail(), encashment.getUser().getEmail());
        return mapToResponse(updated);
    }

    private LeaveEncashmentResponse mapToResponse(LeaveEncashmentRequest req) {
        User u = req.getUser();
        User app = req.getApprovedBy();
        return LeaveEncashmentResponse.builder()
                .id(req.getId())
                .userId(u.getId())
                .employeeName(u.getFullName())
                .employeeEmail(u.getEmail())
                .departmentName(u.getDepartment() != null ? u.getDepartment().getName() : "General")
                .leaveTypeId(req.getLeaveType().getId())
                .leaveTypeName(req.getLeaveType().getName())
                .daysRequested(req.getDaysRequested())
                .year(req.getYear())
                .reason(req.getReason())
                .status(req.getStatus())
                .approvedById(app != null ? app.getId() : null)
                .approvedByName(app != null ? app.getFullName() : null)
                .comments(req.getComments())
                .actionedAt(req.getActionedAt())
                .createdAt(req.getCreatedAt())
                .build();
    }
}
