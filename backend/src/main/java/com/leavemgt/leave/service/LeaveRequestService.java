package com.leavemgt.leave.service;

import com.leavemgt.identity.entity.RelationshipType;
import com.leavemgt.identity.entity.ReportingHierarchy;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.ReportingHierarchyRepository;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.leave.dto.ApprovalDecisionRequest;
import com.leavemgt.leave.dto.LeaveApprovalResponse;
import com.leavemgt.leave.dto.LeaveRequestResponse;
import com.leavemgt.leave.dto.SubmitLeaveRequest;
import com.leavemgt.leave.entity.*;
import com.leavemgt.leave.repository.BalanceTransactionRepository;
import com.leavemgt.leave.repository.LeaveApprovalRepository;
import com.leavemgt.leave.repository.LeaveBalanceRepository;
import com.leavemgt.leave.repository.LeaveRequestRepository;
import com.leavemgt.leave.repository.LeaveTypeRepository;
import com.leavemgt.platform.service.EventPublisherService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.leavemgt.leave.dto.DepartmentOverlapResponse;
import com.leavemgt.leave.dto.TeamCapacityDayResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Set;

@Service
public class LeaveRequestService {

    private static final Logger log = LoggerFactory.getLogger(LeaveRequestService.class);

    @Value("${app.leave.attachment-storage-dir:uploads/leave}")
    private String attachmentStorageDir;

    @Value("${app.leave.max-attachment-size-bytes:10485760}")
    private long maxAttachmentSizeBytes;

    @Value("${app.leave.allowed-attachment-extensions:pdf,png,jpg,jpeg,gif,webp,doc,docx}")
    private String allowedAttachmentExtensions;

    private final LeaveRequestRepository leaveRequestRepository;
    private final LeaveApprovalRepository leaveApprovalRepository;
    private final LeaveBalanceRepository leaveBalanceRepository;
    private final LeaveTypeRepository leaveTypeRepository;
    private final BalanceTransactionRepository transactionRepository;
    private final ReportingHierarchyRepository reportingHierarchyRepository;
    private final UserRepository userRepository;
    private final EventPublisherService eventPublisherService;
    private final HolidayService holidayService;
    private final LeaveBalanceService leaveBalanceService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

    public LeaveRequestService(LeaveRequestRepository leaveRequestRepository,
                               LeaveApprovalRepository leaveApprovalRepository,
                               LeaveBalanceRepository leaveBalanceRepository,
                               LeaveTypeRepository leaveTypeRepository,
                               BalanceTransactionRepository transactionRepository,
                               ReportingHierarchyRepository reportingHierarchyRepository,
                               UserRepository userRepository,
                               EventPublisherService eventPublisherService,
                               HolidayService holidayService,
                               LeaveBalanceService leaveBalanceService) {
        this.leaveRequestRepository = leaveRequestRepository;
        this.leaveApprovalRepository = leaveApprovalRepository;
        this.leaveBalanceRepository = leaveBalanceRepository;
        this.leaveTypeRepository = leaveTypeRepository;
        this.transactionRepository = transactionRepository;
        this.reportingHierarchyRepository = reportingHierarchyRepository;
        this.userRepository = userRepository;
        this.eventPublisherService = eventPublisherService;
        this.holidayService = holidayService;
        this.leaveBalanceService = leaveBalanceService;
    }

    @Transactional
    public LeaveRequestResponse submitRequest(SubmitLeaveRequest request, UUID callerId) {
        return submitRequest(request, callerId, false);
    }

    @Transactional
    public LeaveRequestResponse submitRequest(SubmitLeaveRequest request, UUID callerId, boolean isCallerHrAdmin) {
        // Support applying on behalf of employee for Managers and HR Admins
        UUID targetEmployeeId = callerId;
        if (request.getEmployeeId() != null && !request.getEmployeeId().equals(callerId)) {
            boolean isManager = reportingHierarchyRepository.existsByEmployeeIdAndManagerIdAndIsActiveTrue(request.getEmployeeId(), callerId);
            if (!isCallerHrAdmin && !isManager) {
                throw new AccessDeniedException("You are not authorized to apply for leave on behalf of this employee");
            }
            targetEmployeeId = request.getEmployeeId();
        }

        final UUID employeeId = targetEmployeeId;
        // 1. Acquire per-user pessimistic lock FIRST to serialize concurrent leave submissions
        // and prevent duplicate overlapping requests across all leave types.
        User employee = userRepository.findByIdWithLock(employeeId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found with ID: " + employeeId));

        if (!"ACTIVE".equalsIgnoreCase(employee.getStatus())) {
            throw new IllegalArgumentException("Inactive employees cannot submit leave requests");
        }

        String validatedAttachmentUrl = validateAndResolveAttachmentUrl(request.getAttachmentUrl(), callerId, employeeId);

        // 2. Validate leave type
        LeaveType leaveType = leaveTypeRepository.findById(request.getLeaveTypeId())
                .orElseThrow(() -> new IllegalArgumentException("Leave type not found with ID: " + request.getLeaveTypeId()));

        if (!Boolean.TRUE.equals(leaveType.getIsActive())) {
            throw new IllegalArgumentException("Leave type '" + leaveType.getName() + "' is inactive");
        }

        // 2b. Parental leave eligibility checks (gender & conflicting parental type in same year)
        String typeCodeUpper = leaveType.getCode() != null ? leaveType.getCode().trim().toUpperCase() : "";
        String requiredGender = leaveType.getEligibleGender();
        if ((requiredGender == null || requiredGender.isBlank()) && typeCodeUpper.contains("MATERNITY")) {
            requiredGender = "FEMALE";
        } else if ((requiredGender == null || requiredGender.isBlank()) && typeCodeUpper.contains("PATERNITY")) {
            requiredGender = "MALE";
        }
        if (requiredGender != null && !requiredGender.isBlank()) {
            String empGender = employee.getGender() != null ? employee.getGender().trim().toUpperCase() : "";
            if (empGender.isBlank() || "UNSPECIFIED".equals(empGender)) {
                throw new IllegalArgumentException(
                        "Employee gender eligibility is not set on your profile for " + leaveType.getName() + ". Please ask HR Admin to update your profile.");
            }
            if (!requiredGender.equalsIgnoreCase(empGender)) {
                throw new IllegalArgumentException(
                        leaveType.getName() + " is restricted to " + requiredGender.toLowerCase() + " employees.");
            }
        }

        // 3. Validate dates
        LocalDate startDate = request.getStartDate();
        LocalDate endDate = request.getEndDate();

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("Start date cannot be after end date");
        }

        if (typeCodeUpper.contains("MATERNITY") || typeCodeUpper.contains("PATERNITY")) {
            int reqYear = startDate.getYear();
            String conflictingParentalCode = typeCodeUpper.contains("MATERNITY") ? "PATERNITY" : "MATERNITY";
            boolean hasConflictingParental = leaveRequestRepository.findAllByUserIdOrderByCreatedAtDesc(employeeId).stream()
                    .filter(existing -> existing.getStatus() == LeaveRequestStatus.PENDING || existing.getStatus() == LeaveRequestStatus.APPROVED)
                    .filter(existing -> existing.getStartDate() != null && existing.getStartDate().getYear() == reqYear)
                    .anyMatch(existing -> existing.getLeaveType() != null
                            && existing.getLeaveType().getCode() != null
                            && existing.getLeaveType().getCode().toUpperCase().contains(conflictingParentalCode));
            if (hasConflictingParental) {
                throw new IllegalArgumentException("Employees cannot hold both Maternity and Paternity leave within the same calendar year");
            }
        }

        boolean isRetroactivePermitted = leaveType.getName().toLowerCase().contains("sick") ||
                                         leaveType.getName().toLowerCase().contains("emergency") ||
                                         leaveType.getName().toLowerCase().contains("compassionate");
        if (startDate.isBefore(LocalDate.now())) {
            if (!isRetroactivePermitted) {
                throw new IllegalArgumentException("Leave start date cannot be in the past for " + leaveType.getName());
            }
            if (startDate.isBefore(LocalDate.now().minusDays(14))) {
                throw new IllegalArgumentException("Retroactive leave request for " + leaveType.getName() + " cannot exceed 14 days in the past");
            }
        }

        // 4. Calculate working days (Monday - Friday, excluding gazetted public holidays)
        boolean isHalfDay = Boolean.TRUE.equals(request.getIsHalfDay());
        String halfDayPeriod = request.getHalfDayPeriod() != null ? request.getHalfDayPeriod().toUpperCase().trim() : "MORNING";
        if (isHalfDay) {
            if (!startDate.isEqual(endDate)) {
                throw new IllegalArgumentException("Half-day leave requests must have the same start and end date");
            }
            if (!"MORNING".equals(halfDayPeriod) && !"AFTERNOON".equals(halfDayPeriod)) {
                halfDayPeriod = "MORNING";
            }
        }

        long workingDays = holidayService.calculateWorkingDays(startDate, endDate);
        if (workingDays == 0) {
            throw new IllegalArgumentException("Leave request must include at least one working day (weekends and gazetted public holidays are excluded)");
        }
        if (Boolean.TRUE.equals(leaveType.getRequiresAttachment()) && validatedAttachmentUrl == null) {
            throw new IllegalArgumentException("A supporting document attachment is required for " + leaveType.getName());
        }
        BigDecimal requestedDays = isHalfDay ? new BigDecimal("0.50") : BigDecimal.valueOf(workingDays);
        Map<Integer, BigDecimal> daysByYear = splitDaysByCalendarYear(startDate, endDate, requestedDays);

        // Optional coverage delegate
        User delegate = null;
        if (request.getDelegateId() != null) {
            if (request.getDelegateId().equals(employeeId)) {
                throw new IllegalArgumentException("You cannot designate yourself as your coverage delegate");
            }
            delegate = userRepository.findById(request.getDelegateId())
                    .filter(u -> "ACTIVE".equalsIgnoreCase(u.getStatus()))
                    .orElseThrow(() -> new IllegalArgumentException("Coverage delegate not found or inactive"));
        }

        // 5. Overlap check
        List<LeaveRequestStatus> activeStatuses = List.of(LeaveRequestStatus.PENDING, LeaveRequestStatus.APPROVED);
        List<LeaveRequest> overlaps = leaveRequestRepository.findOverlappingRequests(
                employeeId, startDate, endDate, activeStatuses);
        if (!overlaps.isEmpty()) {
            throw new IllegalArgumentException("A pending or approved leave request already exists for the selected date range");
        }

        // 6. Find reporting line manager for approval routing (with HR Admin fallback)
        List<ReportingHierarchy> hierarchyList = reportingHierarchyRepository.findActiveHierarchyForEmployeeAndType(
                employeeId, RelationshipType.DIRECT, LocalDate.now());
        if (hierarchyList.isEmpty()) {
            hierarchyList = reportingHierarchyRepository.findActiveHierarchyForEmployee(employeeId, LocalDate.now());
        }

        User manager = null;
        if (!hierarchyList.isEmpty() && hierarchyList.get(0).getManager() != null
                && !hierarchyList.get(0).getManager().getId().equals(employeeId)) {
            manager = hierarchyList.get(0).getManager();
        } else {
            // Fallback to another active HR Admin, or another active Line Manager (never self)
            List<User> activeHrAdmins = userRepository.findActiveByRoleName("HR_ADMIN");
            manager = activeHrAdmins.stream()
                    .filter(u -> !u.getId().equals(employeeId))
                    .findFirst()
                    .orElseGet(() -> userRepository.findActiveByRoleName("LINE_MANAGER").stream()
                            .filter(u -> !u.getId().equals(employeeId))
                            .findFirst()
                            .orElseThrow(() -> new IllegalStateException(
                                    "Cannot submit leave request: no eligible secondary approver (line manager or another HR Administrator) is configured.")));
            log.info("No direct manager assigned for employee {}; routing approval to {}",
                    employee.getEmail(), manager.getEmail());
        }

        // 7. Balance check & pessimistic hold split by calendar year (auto-initializing if first time accessing a year)
        Map<Integer, LeaveBalance> lockedBalancesByYear = new java.util.TreeMap<>();
        for (Map.Entry<Integer, BigDecimal> entry : daysByYear.entrySet()) {
            int year = entry.getKey();
            BigDecimal daysForYear = entry.getValue();
            LeaveBalance balance = leaveBalanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                    employeeId, leaveType.getId(), year)
                    .orElseGet(() -> {
                        leaveBalanceService.initializeBalancesForUser(employee, year);
                        return leaveBalanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                                employeeId, leaveType.getId(), year)
                                .orElseThrow(() -> new IllegalArgumentException("No leave balance record found for " + leaveType.getName() + " in year " + year));
                    });

            BigDecimal availableDays = balance.getAvailableDays();
            if (daysForYear.compareTo(availableDays) > 0) {
                throw new IllegalArgumentException(String.format(
                        "Insufficient leave balance for year %d. Requested: %s days, Available: %s days",
                        year, daysForYear, availableDays));
            }
            lockedBalancesByYear.put(year, balance);
        }

        for (Map.Entry<Integer, BigDecimal> entry : daysByYear.entrySet()) {
            LeaveBalance balance = lockedBalancesByYear.get(entry.getKey());
            balance.setPendingDays(balance.getPendingDays().add(entry.getValue()));
            leaveBalanceRepository.save(balance);
        }

        // 8. Persist Leave Request & Initial Approval Step
        LeaveRequest leaveRequest = LeaveRequest.builder()
                .user(employee)
                .leaveType(leaveType)
                .startDate(startDate)
                .endDate(endDate)
                .totalDays(requestedDays)
                .reason(request.getReason())
                .status(LeaveRequestStatus.PENDING)
                .attachmentUrl(validatedAttachmentUrl)
                .documentType(request.getDocumentType() != null && !request.getDocumentType().isBlank() ? request.getDocumentType().trim() : null)
                .documentNumber(request.getDocumentNumber() != null && !request.getDocumentNumber().isBlank() ? request.getDocumentNumber().trim() : null)
                .medicalCertIssueDate(request.getMedicalCertIssueDate())
                .isHalfDay(isHalfDay)
                .halfDayPeriod(isHalfDay ? halfDayPeriod : null)
                .delegate(delegate)
                .build();

        LeaveApproval approval = LeaveApproval.builder()
                .leaveRequest(leaveRequest)
                .approver(manager)
                .stepOrder(1)
                .status(ApprovalStatus.PENDING)
                .build();
        leaveRequest.getApprovals().add(approval);

        // Multi-stage approval routing: Check if employee has a secondary dotted-line manager
        List<ReportingHierarchy> dottedList = reportingHierarchyRepository.findActiveHierarchyForEmployeeAndType(
                employeeId, RelationshipType.DOTTED_LINE, LocalDate.now());
        if (!dottedList.isEmpty() && dottedList.get(0).getManager() != null
                && !dottedList.get(0).getManager().getId().equals(manager.getId())) {
            User secondaryManager = dottedList.get(0).getManager();
            LeaveApproval secondaryApproval = LeaveApproval.builder()
                    .leaveRequest(leaveRequest)
                    .approver(secondaryManager)
                    .stepOrder(2)
                    .status(ApprovalStatus.PENDING)
                    .build();
            leaveRequest.getApprovals().add(secondaryApproval);
            log.info("Multi-stage approval configured for employee {}: Step 1 -> {}, Step 2 -> {}",
                    employee.getEmail(), manager.getEmail(), secondaryManager.getEmail());
        }

        LeaveRequest saved = leaveRequestRepository.save(leaveRequest);

        if (auditLogService != null) {
            auditLogService.log(employee.getId(), employee.getEmail(), "LEAVE_REQUESTED", "LEAVE_REQUEST", saved.getId().toString(), "Requested " + saved.getTotalDays() + " days of " + leaveType.getName(), null);
        }

        log.info("Leave request {} submitted by employee {} for {} days, routed to manager {}",
                saved.getId(), employee.getEmail(), requestedDays, manager.getEmail());

        // Publish LeaveRequested event for outbox and notification webhooks
        Map<String, Object> reqPayload = new HashMap<>();
        reqPayload.put("leaveRequestId", saved.getId().toString());
        reqPayload.put("employeeId", saved.getUser().getId().toString());
        reqPayload.put("employeeName", saved.getUser().getFullName());
        reqPayload.put("employeeEmail", saved.getUser().getEmail());
        reqPayload.put("leaveTypeName", saved.getLeaveType().getName());
        reqPayload.put("startDate", saved.getStartDate().toString());
        reqPayload.put("endDate", saved.getEndDate().toString());
        reqPayload.put("totalDays", saved.getTotalDays().toString());
        reqPayload.put("managerId", manager.getId().toString());
        reqPayload.put("managerEmail", manager.getEmail());
        eventPublisherService.publishEvent("LeaveRequested", "LEAVE", reqPayload);

        return mapToResponse(saved);
    }

    @Transactional
    public LeaveRequestResponse approveRequest(UUID requestId, ApprovalDecisionRequest decision, UUID callerId, boolean isHrAdmin) {
        LeaveRequest request = leaveRequestRepository.findByIdWithLock(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Leave request not found: " + requestId));

        if (request.getStatus() != LeaveRequestStatus.PENDING) {
            throw new IllegalStateException("Leave request cannot be approved because it is already " + request.getStatus());
        }

        if (request.getUser().getId().equals(callerId)) {
            throw new AccessDeniedException("Self-approval of your own leave request is not permitted");
        }

        User caller = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        List<LeaveApproval> approvals = leaveApprovalRepository.findByLeaveRequestId(requestId);
        LeaveApproval pendingApproval = approvals.stream()
                .filter(a -> a.getStatus() == ApprovalStatus.PENDING)
                .min(Comparator.comparing(LeaveApproval::getStepOrder))
                .orElseThrow(() -> new IllegalStateException("No pending approval found for leave request: " + requestId));

        boolean isAssignedApprover = pendingApproval.getApprover().getId().equals(callerId);
        if (!isAssignedApprover && !isHrAdmin) {
            throw new AccessDeniedException("You are not authorized to approve this leave request. Only the assigned manager or HR Admin can approve.");
        }

        // Update approval record
        String comment = decision != null ? decision.getComments() : null;
        if (!isAssignedApprover && isHrAdmin) {
            pendingApproval.setApprover(caller);
            if (comment == null || comment.isBlank()) {
                comment = "Approved by HR Admin on behalf of assigned manager";
            }
        }
        pendingApproval.setStatus(ApprovalStatus.APPROVED);
        pendingApproval.setComments(comment);
        pendingApproval.setActionedAt(OffsetDateTime.now());
        leaveApprovalRepository.save(pendingApproval);

        // Multi-stage progression: Check if there is another pending stage (unless HR Admin overrides all)
        boolean hasNextPendingStage = !isHrAdmin && approvals.stream()
                .anyMatch(a -> a.getStepOrder() > pendingApproval.getStepOrder() && a.getStatus() == ApprovalStatus.PENDING);

        if (hasNextPendingStage) {
            log.info("Leave request {} Step {} APPROVED by {}; waiting for subsequent stage",
                    requestId, pendingApproval.getStepOrder(), caller.getEmail());
            return mapToResponse(request);
        }

        // If HR Admin approved, mark any remaining pending steps as APPROVED by HR Admin
        if (isHrAdmin) {
            for (LeaveApproval a : approvals) {
                if (a.getStatus() == ApprovalStatus.PENDING) {
                    a.setStatus(ApprovalStatus.APPROVED);
                    a.setApprover(caller);
                    a.setActionedAt(OffsetDateTime.now());
                    a.setComments("Fast-tracked by HR Admin");
                    leaveApprovalRepository.save(a);
                }
            }
        }

        // Balance deduction & release of pending hold split by calendar year
        Map<Integer, BigDecimal> daysByYear = splitDaysByCalendarYear(
                request.getStartDate(), request.getEndDate(), request.getTotalDays());
        String baseDescription = "Leave approval for request " + requestId;
        if (isHrAdmin && !isAssignedApprover) {
            baseDescription += " (Approved by HR Admin " + caller.getEmail() + " on behalf of assigned manager)";
        }

        for (Map.Entry<Integer, BigDecimal> entry : daysByYear.entrySet()) {
            int year = entry.getKey();
            BigDecimal daysForYear = entry.getValue();
            LeaveBalance balance = leaveBalanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                    request.getUser().getId(), request.getLeaveType().getId(), year)
                    .orElseThrow(() -> new IllegalStateException("Leave balance record not found for employee in year " + year));

            BigDecimal newPending = balance.getPendingDays().subtract(daysForYear);
            if (newPending.compareTo(BigDecimal.ZERO) < 0) {
                newPending = BigDecimal.ZERO;
            }
            balance.setPendingDays(newPending);
            balance.setUsedDays(balance.getUsedDays().add(daysForYear));

            if (balance.getUsedDays().compareTo(balance.getTotalPoolDays()) > 0) {
                throw new IllegalStateException("Integrity violation: used days exceeds total accrued, carried over, and comp-off days for year " + year);
            }
            leaveBalanceRepository.save(balance);

            BalanceTransaction tx = BalanceTransaction.builder()
                    .leaveBalance(balance)
                    .transactionType(TransactionType.DEDUCTION)
                    .amountDays(daysForYear)
                    .description(baseDescription)
                    .createdBy(caller)
                    .build();
            transactionRepository.save(tx);
        }

        // Update leave request status
        request.setStatus(LeaveRequestStatus.APPROVED);
        LeaveRequest updated = leaveRequestRepository.save(request);

        if (auditLogService != null) {
            auditLogService.log(caller.getId(), caller.getEmail(), "LEAVE_APPROVED", "LEAVE_REQUEST", updated.getId().toString(), "Approved leave request for " + updated.getUser().getFullName(), null);
        }

        log.info("Leave request {} APPROVED by user {} (isHrAdmin={})", requestId, caller.getEmail(), isHrAdmin);

        // Publish LeaveApproved event in the same transaction
        Map<String, Object> eventPayload = new HashMap<>();
        eventPayload.put("leaveRequestId", updated.getId().toString());
        eventPayload.put("employeeId", updated.getUser().getId().toString());
        eventPayload.put("employeeName", updated.getUser().getFullName());
        eventPayload.put("startDate", updated.getStartDate().toString());
        eventPayload.put("endDate", updated.getEndDate().toString());
        eventPayload.put("delegateId", updated.getDelegate() != null ? updated.getDelegate().getId().toString() : "");
        eventPayload.put("delegateName", updated.getDelegate() != null ? updated.getDelegate().getFullName() : "");

        eventPublisherService.publishEvent("LeaveApproved", "LEAVE", eventPayload);

        return mapToResponse(updated);
    }

    @Transactional
    public LeaveRequestResponse rejectRequest(UUID requestId, ApprovalDecisionRequest decision, UUID callerId, boolean isHrAdmin) {
        LeaveRequest request = leaveRequestRepository.findByIdWithLock(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Leave request not found: " + requestId));

        if (request.getStatus() != LeaveRequestStatus.PENDING) {
            throw new IllegalStateException("Leave request cannot be rejected because it is already " + request.getStatus());
        }

        if (request.getUser().getId().equals(callerId)) {
            throw new AccessDeniedException("Self-rejection of your own leave request is not permitted");
        }

        User caller = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        List<LeaveApproval> approvals = leaveApprovalRepository.findByLeaveRequestId(requestId);
        LeaveApproval pendingApproval = approvals.stream()
                .filter(a -> a.getStatus() == ApprovalStatus.PENDING)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No pending approval found for leave request: " + requestId));

        boolean isAssignedApprover = pendingApproval.getApprover().getId().equals(callerId);
        if (!isAssignedApprover && !isHrAdmin) {
            throw new AccessDeniedException("You are not authorized to reject this leave request. Only the assigned manager or HR Admin can reject.");
        }

        String comment = decision != null && decision.getComments() != null ? decision.getComments().trim() : null;
        if (comment == null || comment.isBlank()) {
            throw new IllegalArgumentException("A rejection reason/comment is required when rejecting a leave request");
        }

        // Release pending hold on balance across all spanned years
        Map<Integer, BigDecimal> daysByYear = splitDaysByCalendarYear(
                request.getStartDate(), request.getEndDate(), request.getTotalDays());
        for (Map.Entry<Integer, BigDecimal> entry : daysByYear.entrySet()) {
            leaveBalanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                    request.getUser().getId(), request.getLeaveType().getId(), entry.getKey())
                    .ifPresent(balance -> {
                        BigDecimal newPending = balance.getPendingDays().subtract(entry.getValue());
                        if (newPending.compareTo(BigDecimal.ZERO) < 0) {
                            newPending = BigDecimal.ZERO;
                        }
                        balance.setPendingDays(newPending);
                        leaveBalanceRepository.save(balance);
                    });
        }

        if (isHrAdmin && !isAssignedApprover) {
            pendingApproval.setApprover(caller);
        }

        pendingApproval.setStatus(ApprovalStatus.REJECTED);
        pendingApproval.setComments(comment);
        pendingApproval.setActionedAt(OffsetDateTime.now());
        leaveApprovalRepository.save(pendingApproval);

        request.setStatus(LeaveRequestStatus.REJECTED);
        LeaveRequest updated = leaveRequestRepository.save(request);

        if (auditLogService != null) {
            auditLogService.log(caller.getId(), caller.getEmail(), "LEAVE_REJECTED", "LEAVE_REQUEST", updated.getId().toString(), "Rejected leave request for " + updated.getUser().getFullName(), null);
        }

        Map<String, Object> rejectPayload = new HashMap<>();
        rejectPayload.put("leaveRequestId", updated.getId().toString());
        rejectPayload.put("employeeId", updated.getUser().getId().toString());
        rejectPayload.put("employeeEmail", updated.getUser().getEmail());
        rejectPayload.put("startDate", updated.getStartDate().toString());
        rejectPayload.put("endDate", updated.getEndDate().toString());
        rejectPayload.put("leaveTypeName", updated.getLeaveType().getName());
        rejectPayload.put("reason", comment);
        eventPublisherService.publishEvent("LeaveRejected", "LEAVE", rejectPayload);

        log.info("Leave request {} REJECTED by user {} (isHrAdmin={})", requestId, caller.getEmail(), isHrAdmin);

        return mapToResponse(updated);
    }

    @Transactional
    public LeaveRequestResponse cancelRequest(UUID requestId, UUID callerId) {
        LeaveRequest request = leaveRequestRepository.findByIdWithLock(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Leave request not found: " + requestId));

        if (!request.getUser().getId().equals(callerId)) {
            throw new AccessDeniedException("You are only permitted to cancel your own leave requests");
        }

        if (request.getStatus() != LeaveRequestStatus.PENDING && request.getStatus() != LeaveRequestStatus.APPROVED) {
            throw new IllegalStateException("Cannot cancel leave request: Only PENDING or APPROVED requests can be cancelled (current status: " + request.getStatus() + ")");
        }

        // Prevent retroactive cancellation and fraudulent balance refunds for leave periods already commenced or passed
        if (request.getStatus() == LeaveRequestStatus.APPROVED && !request.getStartDate().isAfter(LocalDate.now())) {
            throw new IllegalStateException("Approved leave cannot be cancelled once the leave period has commenced or passed. Please contact HR for adjustments.");
        }

        Map<Integer, BigDecimal> daysByYear = splitDaysByCalendarYear(
                request.getStartDate(), request.getEndDate(), request.getTotalDays());
        for (Map.Entry<Integer, BigDecimal> entry : daysByYear.entrySet()) {
            BigDecimal daysForYear = entry.getValue();
            leaveBalanceRepository.findByUserIdAndLeaveTypeIdAndYearWithLock(
                    request.getUser().getId(), request.getLeaveType().getId(), entry.getKey())
                    .ifPresent(balance -> {
                        if (request.getStatus() == LeaveRequestStatus.APPROVED) {
                            BigDecimal newUsed = balance.getUsedDays().subtract(daysForYear);
                            if (newUsed.compareTo(BigDecimal.ZERO) < 0) {
                                newUsed = BigDecimal.ZERO;
                            }
                            balance.setUsedDays(newUsed);
                            leaveBalanceRepository.save(balance);

                            BalanceTransaction tx = BalanceTransaction.builder()
                                    .leaveBalance(balance)
                                    .transactionType(TransactionType.REVERSAL)
                                    .amountDays(daysForYear)
                                    .description("Reversal due to cancellation of approved leave request " + requestId)
                                    .createdBy(request.getUser())
                                    .build();
                            transactionRepository.save(tx);
                        } else {
                            BigDecimal newPending = balance.getPendingDays().subtract(daysForYear);
                            if (newPending.compareTo(BigDecimal.ZERO) < 0) {
                                newPending = BigDecimal.ZERO;
                            }
                            balance.setPendingDays(newPending);
                            leaveBalanceRepository.save(balance);
                        }
                    });
        }

        request.setStatus(LeaveRequestStatus.CANCELLED);
        LeaveRequest updated = leaveRequestRepository.save(request);

        if (auditLogService != null) {
            auditLogService.log(callerId, updated.getUser().getEmail(), "LEAVE_CANCELLED", "LEAVE_REQUEST", updated.getId().toString(), "Cancelled leave request", null);
        }

        log.info("Leave request {} CANCELLED by employee {}", requestId, callerId);

        // Publish LeaveCancelled event in the same transaction
        eventPublisherService.publishEvent(
                "LeaveCancelled",
                "LEAVE",
                Map.of(
                        "leaveRequestId", updated.getId().toString(),
                        "employeeId", updated.getUser().getId().toString(),
                        "startDate", updated.getStartDate().toString(),
                        "endDate", updated.getEndDate().toString()
                )
        );

        return mapToResponse(updated);
    }

    @Transactional(readOnly = true)
    public List<LeaveRequestResponse> getMyRequests(UUID employeeId) {
        return leaveRequestRepository.findAllByUserIdOrderByCreatedAtDesc(employeeId).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<LeaveRequestResponse> getAllRequests(UUID callerId, boolean isHrAdmin) {
        List<LeaveRequest> requests;
        if (isHrAdmin) {
            requests = leaveRequestRepository.findAllByOrderByCreatedAtDesc();
        } else {
            requests = leaveRequestRepository.findAllByUserIdOrderByCreatedAtDesc(callerId);
        }
        return requests.stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<LeaveRequestResponse> getPendingApprovalsForCaller(UUID callerId, boolean isHrAdmin) {
        List<LeaveApproval> pendingApprovals;
        if (isHrAdmin) {
            pendingApprovals = leaveApprovalRepository.findByStatusOrderByCreatedAtDesc(ApprovalStatus.PENDING);
        } else {
            pendingApprovals = leaveApprovalRepository.findByApproverIdAndStatusOrderByCreatedAtDesc(callerId, ApprovalStatus.PENDING);
        }

        return pendingApprovals.stream()
                .map(LeaveApproval::getLeaveRequest)
                .filter(lr -> lr != null && lr.getStatus() == LeaveRequestStatus.PENDING)
                .filter(lr -> lr.getUser() == null || !lr.getUser().getId().equals(callerId))
                .distinct()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public LeaveRequestResponse getRequestById(UUID requestId, UUID callerId, boolean isHrAdmin) {
        LeaveRequest request = leaveRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Leave request not found: " + requestId));

        boolean isOwner = request.getUser().getId().equals(callerId);
        boolean isApprover = request.getApprovals().stream()
                .anyMatch(a -> a.getApprover() != null && a.getApprover().getId().equals(callerId));

        if (!isOwner && !isApprover && !isHrAdmin) {
            throw new AccessDeniedException("You do not have permission to view this leave request");
        }

        return mapToResponse(request);
    }

    public LeaveRequestResponse mapToResponse(LeaveRequest lr) {
        List<LeaveApprovalResponse> approvalResponses = lr.getApprovals() != null ?
                lr.getApprovals().stream().map(a -> LeaveApprovalResponse.builder()
                        .id(a.getId())
                        .approverId(a.getApprover() != null ? a.getApprover().getId() : null)
                        .approverName(a.getApprover() != null ? a.getApprover().getFullName() : null)
                        .approverEmail(a.getApprover() != null ? a.getApprover().getEmail() : null)
                        .stepOrder(a.getStepOrder())
                        .status(a.getStatus())
                        .comments(a.getComments())
                        .actionedAt(a.getActionedAt())
                        .build()
                ).collect(Collectors.toList()) : List.of();

        return LeaveRequestResponse.builder()
                .id(lr.getId())
                .userId(lr.getUser() != null ? lr.getUser().getId() : null)
                .employeeName(lr.getUser() != null ? lr.getUser().getFullName() : "Employee")
                .employeeEmail(lr.getUser() != null ? lr.getUser().getEmail() : "")
                .leaveTypeId(lr.getLeaveType() != null ? lr.getLeaveType().getId() : null)
                .leaveTypeCode(lr.getLeaveType() != null ? lr.getLeaveType().getCode() : "LEAVE")
                .leaveTypeName(lr.getLeaveType() != null ? lr.getLeaveType().getName() : "Leave")
                .startDate(lr.getStartDate())
                .endDate(lr.getEndDate())
                .totalDays(lr.getTotalDays())
                .reason(lr.getReason())
                .status(lr.getStatus())
                .attachmentUrl(lr.getAttachmentUrl())
                .documentType(lr.getDocumentType())
                .documentNumber(lr.getDocumentNumber())
                .medicalCertIssueDate(lr.getMedicalCertIssueDate())
                .isHalfDay(lr.getIsHalfDay() != null ? lr.getIsHalfDay() : false)
                .halfDayPeriod(lr.getHalfDayPeriod())
                .delegateId(lr.getDelegate() != null ? lr.getDelegate().getId() : null)
                .delegateName(lr.getDelegate() != null ? lr.getDelegate().getFullName() : null)
                .approvals(approvalResponses)
                .createdAt(lr.getCreatedAt())
                .updatedAt(lr.getUpdatedAt())
                .build();
    }

    @Transactional(readOnly = true)
    public List<DepartmentOverlapResponse> getDepartmentOverlap(UUID callerId, LocalDate startDate, LocalDate endDate, UUID departmentId) {
        return getDepartmentOverlap(callerId, startDate, endDate, departmentId, false, false);
    }

    @Transactional(readOnly = true)
    public List<DepartmentOverlapResponse> getDepartmentOverlap(UUID callerId, LocalDate startDate, LocalDate endDate, UUID departmentId, boolean isHrAdmin, boolean isLineManager) {
        User caller = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        UUID callerDeptId = caller.getDepartment() != null ? caller.getDepartment().getId() : null;
        if (departmentId != null && !isHrAdmin) {
            if (callerDeptId == null || !departmentId.equals(callerDeptId)) {
                throw new AccessDeniedException("You are only permitted to view overlap for your own department");
            }
        }

        UUID deptId = departmentId != null ? departmentId : callerDeptId;
        if (deptId == null) {
            return List.of();
        }

        Set<UUID> subordinateIds = java.util.Collections.emptySet();
        if (isLineManager && !isHrAdmin) {
            subordinateIds = reportingHierarchyRepository
                    .findActiveSubordinatesForManager(callerId, LocalDate.now()).stream()
                    .map(rh -> rh.getEmployee().getId())
                    .collect(Collectors.toSet());
        }
        final Set<UUID> visibleSubordinates = subordinateIds;

        List<LeaveRequestStatus> activeStatuses = List.of(LeaveRequestStatus.PENDING, LeaveRequestStatus.APPROVED);
        List<LeaveRequest> overlaps = leaveRequestRepository.findOverlappingDepartmentRequests(
                deptId, startDate, endDate, activeStatuses);

        return overlaps.stream()
                .filter(lr -> !lr.getUser().getId().equals(callerId))
                .map(lr -> {
                    boolean canViewDetails = isHrAdmin || visibleSubordinates.contains(lr.getUser().getId());
                    return DepartmentOverlapResponse.builder()
                            .requestId(lr.getId())
                            .userId(canViewDetails ? lr.getUser().getId() : null)
                            .employeeName(canViewDetails ? lr.getUser().getFullName() : "Colleague")
                            .employeeEmail(canViewDetails ? lr.getUser().getEmail() : null)
                            .departmentName(lr.getUser().getDepartment() != null ? lr.getUser().getDepartment().getName() : "General")
                            .leaveTypeName(canViewDetails ? lr.getLeaveType().getName() : "Away")
                            .startDate(lr.getStartDate())
                            .endDate(lr.getEndDate())
                            .totalDays(lr.getTotalDays())
                            .status(lr.getStatus())
                            .build();
                })
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<TeamCapacityDayResponse> getTeamCapacityHeatmap(UUID callerId, LocalDate startDate, LocalDate endDate, UUID departmentId) {
        return getTeamCapacityHeatmap(callerId, startDate, endDate, departmentId, false, false);
    }

    @Transactional(readOnly = true)
    public List<TeamCapacityDayResponse> getTeamCapacityHeatmap(UUID callerId, LocalDate startDate, LocalDate endDate, UUID departmentId, boolean isHrAdmin, boolean isLineManager) {
        User caller = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        if (startDate == null) {
            startDate = LocalDate.now();
        }
        if (endDate == null) {
            endDate = startDate.plusDays(30);
        }
        if (startDate.isAfter(endDate)) {
            LocalDate tmp = startDate;
            startDate = endDate;
            endDate = tmp;
        }

        UUID callerDeptId = caller.getDepartment() != null ? caller.getDepartment().getId() : null;
        if (departmentId != null && !isHrAdmin) {
            if (callerDeptId == null || !departmentId.equals(callerDeptId)) {
                throw new AccessDeniedException("You are only permitted to view capacity for your own department");
            }
        }

        UUID deptId = departmentId != null ? departmentId : callerDeptId;
        if (deptId == null && !isHrAdmin) {
            // Non-admin user without department sees only their own capacity scope
            deptId = null;
        }

        Set<UUID> subordinateIds = java.util.Collections.emptySet();
        if (isLineManager && !isHrAdmin) {
            subordinateIds = reportingHierarchyRepository
                    .findActiveSubordinatesForManager(callerId, LocalDate.now()).stream()
                    .map(rh -> rh.getEmployee().getId())
                    .collect(Collectors.toSet());
        }
        final Set<UUID> visibleSubordinates = subordinateIds;

        List<User> deptMembers = (deptId != null)
                ? userRepository.findByDepartmentId(deptId)
                : (isHrAdmin ? userRepository.findAll() : List.of(caller));
        int totalMembers = Math.max(1, deptMembers.size());

        List<LeaveRequestStatus> activeStatuses = List.of(LeaveRequestStatus.PENDING, LeaveRequestStatus.APPROVED);
        List<LeaveRequest> overlappingRequests;
        if (deptId != null) {
            overlappingRequests = leaveRequestRepository.findOverlappingDepartmentRequests(deptId, startDate, endDate, activeStatuses);
        } else if (isHrAdmin) {
            overlappingRequests = leaveRequestRepository.findAllOverlappingRequests(startDate, endDate, activeStatuses);
        } else {
            overlappingRequests = leaveRequestRepository.findOverlappingRequests(callerId, startDate, endDate, activeStatuses);
        }

        List<TeamCapacityDayResponse> result = new java.util.ArrayList<>();
        LocalDate curr = startDate;
        while (!curr.isAfter(endDate)) {
            final LocalDate day = curr;
            List<LeaveRequest> dayLeaves = overlappingRequests.stream()
                    .filter(r -> !day.isBefore(r.getStartDate()) && !day.isAfter(r.getEndDate()))
                    .toList();

            int onLeaveCount = (int) dayLeaves.stream()
                    .map(r -> r.getUser() != null ? r.getUser().getId() : null)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .count();

            List<String> onLeaveNames = dayLeaves.stream()
                    .filter(r -> r.getUser() != null)
                    .collect(Collectors.toMap(
                            r -> r.getUser().getId(),
                            r -> {
                                UUID uid = r.getUser().getId();
                                boolean canView = isHrAdmin || uid.equals(callerId) || visibleSubordinates.contains(uid);
                                return canView ? r.getUser().getFullName() : "Away";
                            },
                            (a, b) -> a
                    ))
                    .values().stream()
                    .collect(Collectors.toList());

            int availableCount = Math.max(0, totalMembers - onLeaveCount);
            double capacityPct = Math.round(((double) availableCount / totalMembers * 100.0) * 10.0) / 10.0;
            boolean isBottleneck = capacityPct < 75.0;

            result.add(TeamCapacityDayResponse.builder()
                    .date(day)
                    .dayOfWeek(day.getDayOfWeek().name())
                    .totalDepartmentMembers(totalMembers)
                    .totalActiveEmployees(totalMembers)
                    .onLeaveCount(onLeaveCount)
                    .absentEmployeesCount(onLeaveCount)
                    .availableCount(availableCount)
                    .availableCapacityCount(availableCount)
                    .capacityPercentage(capacityPct)
                    .isBottleneck(isBottleneck)
                    .onLeaveEmployees(onLeaveNames)
                    .absentEmployeeNames(onLeaveNames)
                    .build());

            curr = curr.plusDays(1);
        }

        return result;
    }

    private Map<Integer, BigDecimal> splitDaysByCalendarYear(LocalDate startDate, LocalDate endDate, BigDecimal totalDays) {
        Map<Integer, BigDecimal> byYear = new java.util.TreeMap<>();
        if (startDate == null || endDate == null) {
            return byYear;
        }
        if (startDate.getYear() == endDate.getYear()) {
            byYear.put(startDate.getYear(), totalDays);
            return byYear;
        }
        Map<Integer, Long> counts = new java.util.TreeMap<>();
        LocalDate curr = startDate;
        while (!curr.isAfter(endDate)) {
            if (holidayService.isWorkingDay(curr)) {
                counts.merge(curr.getYear(), 1L, Long::sum);
            }
            curr = curr.plusDays(1);
        }
        for (Map.Entry<Integer, Long> entry : counts.entrySet()) {
            byYear.put(entry.getKey(), BigDecimal.valueOf(entry.getValue()));
        }
        return byYear;
    }

    private static final String ATTACHMENT_PATH_PREFIX = "/api/leave/requests/attachments/";
    private static final java.util.regex.Pattern UPLOADED_ATTACHMENT_ID_PATTERN =
            java.util.regex.Pattern.compile("^[0-9a-fA-F-]{36}_[0-9a-fA-F-]{36}_[a-zA-Z0-9._-]+$");

    private String validateAndResolveAttachmentUrl(String rawAttachmentRef, UUID callerId, UUID employeeId) {
        if (rawAttachmentRef == null || rawAttachmentRef.isBlank()) {
            return null;
        }
        String trimmed = rawAttachmentRef.trim();
        if (trimmed.contains("..") || trimmed.contains("\\") || trimmed.contains("?") || trimmed.contains("#") || trimmed.contains(":")) {
            throw new IllegalArgumentException("Invalid attachment reference: external URLs and unsafe paths are not permitted");
        }
        String fileName;
        if (trimmed.startsWith(ATTACHMENT_PATH_PREFIX)) {
            fileName = trimmed.substring(ATTACHMENT_PATH_PREFIX.length());
        } else if (!trimmed.contains("/")) {
            fileName = trimmed;
        } else {
            throw new IllegalArgumentException("Invalid attachment reference: only files uploaded to this system are accepted");
        }

        if (!UPLOADED_ATTACHMENT_ID_PATTERN.matcher(fileName).matches()) {
            throw new IllegalArgumentException("Invalid attachment file ID format");
        }

        boolean ownedByCaller = callerId != null && fileName.startsWith(callerId + "_");
        boolean ownedByEmployee = employeeId != null && fileName.startsWith(employeeId + "_");
        if (!ownedByCaller && !ownedByEmployee) {
            throw new AccessDeniedException("You may only attach documents uploaded in your own session");
        }

        Path baseDir = Paths.get(attachmentStorageDir).toAbsolutePath().normalize();
        Path resolved = baseDir.resolve(fileName).normalize();
        if (!resolved.startsWith(baseDir) || !Files.isRegularFile(resolved)) {
            throw new IllegalArgumentException("Referenced attachment file was not found in system storage");
        }
        return ATTACHMENT_PATH_PREFIX + fileName;
    }

    public String uploadAttachmentFile(MultipartFile file, UUID callerId) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Attachment file cannot be empty");
        }

        if (file.getSize() > maxAttachmentSizeBytes) {
            long maxMb = maxAttachmentSizeBytes / (1024 * 1024);
            throw new IllegalArgumentException("Attachment file size exceeds maximum limit of " + maxMb + "MB");
        }

        String rawFileName = file.getOriginalFilename() != null ? file.getOriginalFilename().trim() : "attachment";
        String baseName = Paths.get(rawFileName).getFileName().toString();
        String sanitizedFileName = baseName.replaceAll("[^a-zA-Z0-9._-]", "_");

        String lowerName = sanitizedFileName.toLowerCase();
        if (lowerName.endsWith(".exe") || lowerName.endsWith(".bat") || lowerName.endsWith(".sh") || lowerName.endsWith(".dll") || lowerName.endsWith(".cmd")) {
            throw new IllegalArgumentException("Executable file types are strictly prohibited");
        }

        int dotIndex = sanitizedFileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == sanitizedFileName.length() - 1) {
            throw new IllegalArgumentException("File must have a valid extension");
        }

        Set<String> permittedExtensions = Arrays.stream(allowedAttachmentExtensions.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());

        String extension = sanitizedFileName.substring(dotIndex + 1).toLowerCase();
        if (!permittedExtensions.contains(extension)) {
            throw new IllegalArgumentException("File extension ." + extension + " is not permitted. Permitted types: " + String.join(", ", permittedExtensions));
        }

        com.leavemgt.common.security.FileUploadSecurityValidator.validateMagicBytes(file, extension);

        Path targetDir = Paths.get(attachmentStorageDir);
        Files.createDirectories(targetDir);
        String uniqueFileName = callerId + "_" + UUID.randomUUID() + "_" + sanitizedFileName;
        Path targetPath = targetDir.resolve(uniqueFileName);
        Files.copy(file.getInputStream(), targetPath, StandardCopyOption.REPLACE_EXISTING);

        log.info("Saved leave attachment {} for user {}", uniqueFileName, callerId);
        return "/api/leave/requests/attachments/" + uniqueFileName;
    }

    @Transactional(readOnly = true)
    public Resource getAttachmentResource(String fileName, UUID callerId, boolean isHrAdmin) throws IOException {
        if (fileName == null || fileName.isBlank() || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            throw new IllegalArgumentException("Invalid file name requested");
        }

        // BOLA/IDOR check (fail-closed): restrict to leave request owner, assigned approver, original uploader, or HR Admin
        if (!isHrAdmin) {
            var associatedRequest = leaveRequestRepository.findFirstByAttachmentUrlContaining(fileName);
            if (associatedRequest.isPresent()) {
                LeaveRequest lr = associatedRequest.get();
                boolean isOwner = lr.getUser() != null && lr.getUser().getId().equals(callerId);
                boolean isApprover = lr.getApprovals() != null && lr.getApprovals().stream()
                        .anyMatch(a -> a.getApprover() != null && a.getApprover().getId().equals(callerId));
                if (!isOwner && !isApprover) {
                    throw new AccessDeniedException("You do not have permission to access this leave attachment");
                }
            } else {
                // Unlinked upload: only the original uploader (encoded in filename prefix) may access it
                boolean isUploader = callerId != null && fileName.startsWith(callerId + "_");
                if (!isUploader) {
                    throw new AccessDeniedException("You do not have permission to access this leave attachment");
                }
            }
        }

        Path baseDir = Paths.get(attachmentStorageDir).toAbsolutePath().normalize();
        Path filePath = baseDir.resolve(fileName).normalize();
        if (!filePath.startsWith(baseDir)) {
            throw new IllegalArgumentException("Invalid attachment path requested");
        }
        if (!Files.exists(filePath) || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException("Attachment file not found: " + fileName);
        }

        return new UrlResource(filePath.toUri());
    }

    @Transactional(readOnly = true)
    public byte[] exportCalendarIcs(UUID requestId, UUID callerId, boolean isHrAdmin) {
        LeaveRequest request = leaveRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Leave request not found: " + requestId));

        boolean isOwner = request.getUser().getId().equals(callerId);
        boolean isApprover = request.getApprovals().stream()
                .anyMatch(a -> a.getApprover() != null && a.getApprover().getId().equals(callerId));

        if (!isOwner && !isApprover && !isHrAdmin) {
            throw new AccessDeniedException("You do not have permission to export calendar for this leave request");
        }

        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyyMMdd");
        DateTimeFormatter utcFormat = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
        String dtStamp = OffsetDateTime.now(java.time.ZoneOffset.UTC).format(utcFormat);
        String dtStart = request.getStartDate().format(dtf);
        String dtEnd = request.getEndDate().plusDays(1).format(dtf);

        String employeeName = request.getUser().getFullName();
        String leaveTypeName = request.getLeaveType().getName();
        String summary = "Leave: " + leaveTypeName + " - " + employeeName;
        String cleanReason = request.getReason() != null ? request.getReason().replace("\n", " ").replace("\r", " ") : "";
        String description = "Employee: " + employeeName + "\\nLeave Type: " + leaveTypeName +
                "\\nTotal Days: " + request.getTotalDays() + "\\nReason: " + cleanReason +
                "\\nStatus: " + request.getStatus();

        String icsContent = "BEGIN:VCALENDAR\r\n" +
                "VERSION:2.0\r\n" +
                "PRODID:-//Leave Management System//EN\r\n" +
                "CALSCALE:GREGORIAN\r\n" +
                "METHOD:PUBLISH\r\n" +
                "BEGIN:VEVENT\r\n" +
                "UID:leave-" + request.getId() + "@" + (request.getUser() != null && request.getUser().getEmail() != null && request.getUser().getEmail().contains("@") ? request.getUser().getEmail().substring(request.getUser().getEmail().indexOf('@') + 1) : "leavemgt.local") + "\r\n" +
                "DTSTAMP:" + dtStamp + "\r\n" +
                "DTSTART;VALUE=DATE:" + dtStart + "\r\n" +
                "DTEND;VALUE=DATE:" + dtEnd + "\r\n" +
                "SUMMARY:" + summary + "\r\n" +
                "DESCRIPTION:" + description + "\r\n" +
                "STATUS:CONFIRMED\r\n" +
                "TRANSP:OPAQUE\r\n" +
                "END:VEVENT\r\n" +
                "END:VCALENDAR\r\n";

        return icsContent.getBytes(StandardCharsets.UTF_8);
    }
}
