package com.leavemgt;

import com.leavemgt.auth.controller.AuthController;
import com.leavemgt.auth.dto.ChangePasswordRequest;
import com.leavemgt.auth.dto.LoginRequest;
import com.leavemgt.auth.service.AuthService;
import com.leavemgt.common.exception.GlobalExceptionHandler;
import com.leavemgt.common.security.JwtAuthenticationFilter;
import com.leavemgt.common.security.JwtService;
import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.helpdesk.dto.CreateTicketRequest;
import com.leavemgt.helpdesk.entity.SupportQueue;
import com.leavemgt.helpdesk.entity.TicketCategory;
import com.leavemgt.helpdesk.entity.TicketPriority;
import com.leavemgt.helpdesk.repository.*;
import com.leavemgt.helpdesk.service.TicketService;
import com.leavemgt.identity.entity.*;
import com.leavemgt.identity.repository.DepartmentRepository;
import com.leavemgt.identity.repository.ReportingHierarchyRepository;
import com.leavemgt.identity.repository.RoleRepository;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.identity.service.UserService;
import com.leavemgt.leave.dto.*;
import com.leavemgt.leave.engine.BalanceAccrualEngine;
import com.leavemgt.leave.entity.*;
import com.leavemgt.leave.repository.*;
import com.leavemgt.leave.service.*;
import com.leavemgt.platform.service.EventPublisherService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Unit and standalone MockMvc regression tests for Section 1 Security & Money findings (S1-S12).
 * Runs in CI without requiring an external PostgreSQL instance.
 */
@ExtendWith(MockitoExtension.class)
public class SecurityFindingsRegressionTest {

    @Mock private CompOffRequestRepository compOffRepo;
    @Mock private LeaveBalanceRepository balanceRepo;
    @Mock private LeaveTypeRepository leaveTypeRepo;
    @Mock private LeavePolicyRepository leavePolicyRepo;
    @Mock private BalanceTransactionRepository txRepo;
    @Mock private UserRepository userRepo;
    @Mock private RoleRepository roleRepo;
    @Mock private DepartmentRepository deptRepo;
    @Mock private ReportingHierarchyRepository hierarchyRepo;
    @Mock private LeaveRequestRepository leaveRequestRepo;
    @Mock private LeaveApprovalRepository leaveApprovalRepo;
    @Mock private LeaveEncashmentRequestRepository encashmentRepo;
    @Mock private EventPublisherService eventPublisherService;
    @Mock private HolidayService holidayService;
    @Mock private RefreshTokenService refreshTokenService;
    @Mock private TicketRepository ticketRepo;
    @Mock private TicketCommentRepository commentRepo;
    @Mock private TicketAttachmentRepository attachmentRepo;
    @Mock private TicketRoutingHistoryRepository routingHistoryRepo;
    @Mock private TicketCategoryRepository categoryRepo;
    @Mock private SupportQueueRepository queueRepo;
    @Mock private QueueMemberRepository queueMemberRepo;
    @Mock private SlaPolicyRepository slaPolicyRepo;
    @Mock private PlatformTransactionManager transactionManager;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private LoginRateLimiter rateLimiter;
    private LeaveBalanceService leaveBalanceService;
    private CompOffService compOffService;
    private LeaveEncashmentService encashmentService;
    private LeaveRequestService leaveRequestService;
    private CalendarService calendarService;
    private TicketService ticketService;
    private AuthService authService;
    private UserService userService;

    private User employee;
    private User directManager;
    private User unrelatedManager;
    private User hrAdmin;
    private User secondHrAdmin;
    private Department itDept;
    private Department hrDept;
    private LeaveType annualType;
    private LeaveType sickType;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        passwordEncoder = new BCryptPasswordEncoder(4);
        jwtService = new JwtService(new MockEnvironment());
        ReflectionTestUtils.setField(jwtService, "secret", "");
        ReflectionTestUtils.setField(jwtService, "accessTokenExpirationMs", 1800000L);
        jwtService.validateJwtConfiguration();

        rateLimiter = new LoginRateLimiter();
        ReflectionTestUtils.setField(rateLimiter, "maxFailedAttempts", 5);
        ReflectionTestUtils.setField(rateLimiter, "baseBackoffSeconds", 5L);
        ReflectionTestUtils.setField(rateLimiter, "lockoutDurationMinutes", 15);
        ReflectionTestUtils.setField(rateLimiter, "maxEntries", 1000);

        leaveBalanceService = new LeaveBalanceService(balanceRepo, leaveTypeRepo, leavePolicyRepo, txRepo, userRepo);
        compOffService = new CompOffService(compOffRepo, balanceRepo, leaveTypeRepo, txRepo, userRepo, hierarchyRepo, leaveBalanceService);
        encashmentService = new LeaveEncashmentService(encashmentRepo, balanceRepo, leaveTypeRepo, txRepo, userRepo);
        leaveRequestService = new LeaveRequestService(
                leaveRequestRepo, leaveApprovalRepo, balanceRepo, leaveTypeRepo, txRepo,
                hierarchyRepo, userRepo, eventPublisherService, holidayService, leaveBalanceService
        );
        ReflectionTestUtils.setField(leaveRequestService, "attachmentStorageDir", tempDir.toString());
        ReflectionTestUtils.setField(leaveRequestService, "maxAttachmentSizeBytes", 10_485_760L);
        ReflectionTestUtils.setField(leaveRequestService, "allowedAttachmentExtensions", "pdf,png,jpg,jpeg");

        calendarService = new CalendarService(leaveRequestRepo, hierarchyRepo);
        ticketService = new TicketService(
                ticketRepo, commentRepo, attachmentRepo, routingHistoryRepo,
                categoryRepo, queueRepo, queueMemberRepo, slaPolicyRepo, userRepo, leaveRequestRepo
        );
        authService = new AuthService(
                userRepo, roleRepo, deptRepo, passwordEncoder, jwtService,
                refreshTokenService, rateLimiter, leaveBalanceService
        );
        ReflectionTestUtils.setField(authService, "accessTokenExpirationMs", 1800000L);
        userService = new UserService(
                userRepo, roleRepo, deptRepo, hierarchyRepo, passwordEncoder,
                leaveBalanceService, rateLimiter, refreshTokenService
        );

        itDept = Department.builder().id(UUID.randomUUID()).name("IT").code("IT").build();
        hrDept = Department.builder().id(UUID.randomUUID()).name("HR").code("HR").build();

        Role empRole = Role.builder().id(UUID.randomUUID()).name("EMPLOYEE").build();
        Role mgrRole = Role.builder().id(UUID.randomUUID()).name("LINE_MANAGER").build();
        Role hrRole = Role.builder().id(UUID.randomUUID()).name("HR_ADMIN").build();

        employee = User.builder()
                .id(UUID.randomUUID()).employeeCode("EMP-1").email("emp@org.local")
                .passwordHash(passwordEncoder.encode("Secret123!")).firstName("Jane").lastName("Employee")
                .department(itDept).status("ACTIVE").tokenVersion(0).roles(Set.of(empRole)).build();

        directManager = User.builder()
                .id(UUID.randomUUID()).employeeCode("EMP-2").email("mgr1@org.local")
                .passwordHash(passwordEncoder.encode("Secret123!")).firstName("Direct").lastName("Manager")
                .department(itDept).status("ACTIVE").tokenVersion(0).roles(Set.of(mgrRole)).build();

        unrelatedManager = User.builder()
                .id(UUID.randomUUID()).employeeCode("EMP-3").email("mgr2@org.local")
                .passwordHash(passwordEncoder.encode("Secret123!")).firstName("Other").lastName("Manager")
                .department(hrDept).status("ACTIVE").tokenVersion(0).roles(Set.of(mgrRole)).build();

        hrAdmin = User.builder()
                .id(UUID.randomUUID()).employeeCode("EMP-4").email("hr1@org.local")
                .passwordHash(passwordEncoder.encode("Secret123!")).firstName("HR").lastName("One")
                .department(hrDept).status("ACTIVE").tokenVersion(0).roles(Set.of(hrRole)).build();

        secondHrAdmin = User.builder()
                .id(UUID.randomUUID()).employeeCode("EMP-5").email("hr2@org.local")
                .passwordHash(passwordEncoder.encode("Secret123!")).firstName("HR").lastName("Two")
                .department(hrDept).status("ACTIVE").tokenVersion(0).roles(Set.of(hrRole)).build();

        annualType = LeaveType.builder()
                .id(UUID.randomUUID()).name("Annual Leave").code("ANNUAL")
                .isPaid(true).isEncashable(true).isActive(true).build();
        sickType = LeaveType.builder()
                .id(UUID.randomUUID()).name("Sick Leave").code("SICK")
                .isPaid(true).isEncashable(false).isActive(true).build();
    }

    @Test
    @DisplayName("S1: Comp-off /all, /pending, and /reject enforce caller role & reporting hierarchy")
    void s1_compOffListingAndRejectionEnforceCallerChecks() {
        assertThatThrownBy(() -> compOffService.getAllRequests(employee.getId(), false))
                .isInstanceOf(AccessDeniedException.class);

        when(userRepo.findById(employee.getId())).thenReturn(Optional.of(employee));
        when(hierarchyRepo.findActiveSubordinatesForManager(eq(employee.getId()), any())).thenReturn(List.of());
        assertThatThrownBy(() -> compOffService.getPendingRequests(employee.getId(), false))
                .isInstanceOf(AccessDeniedException.class);

        CompOffRequest claim = CompOffRequest.builder()
                .id(UUID.randomUUID()).user(employee).workedDate(LocalDate.now().minusDays(2))
                .daysEarned(new BigDecimal("2.00")).reason("Weekend deployment").status(CompOffStatus.PENDING).build();
        when(compOffRepo.findByIdWithLock(claim.getId())).thenReturn(Optional.of(claim));
        when(hierarchyRepo.findActiveHierarchyForEmployee(eq(employee.getId()), any()))
                .thenReturn(List.of(ReportingHierarchy.builder().employee(employee).manager(directManager).isActive(true).build()));

        // Plain employee and unrelated manager cannot reject another person's claim
        assertThatThrownBy(() -> compOffService.rejectRequest(claim.getId(), null, unrelatedManager.getId(), false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> compOffService.rejectRequest(claim.getId(), null, employee.getId(), false))
                .isInstanceOf(AccessDeniedException.class);

        // Direct manager CAN reject
        when(userRepo.findById(directManager.getId())).thenReturn(Optional.of(directManager));
        when(compOffRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        CompOffResponse rejected = compOffService.rejectRequest(claim.getId(), null, directManager.getId(), false);
        assertThat(rejected.getStatus()).isEqualTo(CompOffStatus.REJECTED);
    }

    @Test
    @DisplayName("S2 & S3: Comp-off blocks self/unrelated approval, locks row, and prevents duplicate credit")
    void s2s3_compOffBlocksSelfAndUnrelatedApprovalAndLocksRow() {
        CompOffRequest mgrClaim = CompOffRequest.builder()
                .id(UUID.randomUUID()).user(directManager).workedDate(LocalDate.now().minusDays(1))
                .daysEarned(new BigDecimal("2.00")).reason("Release support").status(CompOffStatus.PENDING).build();
        when(compOffRepo.findByIdWithLock(mgrClaim.getId())).thenReturn(Optional.of(mgrClaim));

        // Self-approval refused even for manager or HR
        assertThatThrownBy(() -> compOffService.approveRequest(mgrClaim.getId(), null, directManager.getId(), false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> compOffService.approveRequest(mgrClaim.getId(), null, directManager.getId(), true))
                .isInstanceOf(AccessDeniedException.class);

        // Unrelated manager refused
        when(hierarchyRepo.findActiveHierarchyForEmployee(eq(directManager.getId()), any())).thenReturn(List.of());
        assertThatThrownBy(() -> compOffService.approveRequest(mgrClaim.getId(), null, unrelatedManager.getId(), false))
                .isInstanceOf(AccessDeniedException.class);

        // HR Admin approves once -> credits compOffDays and blocks second approval via status check after lock
        LeaveBalance bal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(directManager).leaveType(annualType).year(LocalDate.now().getYear())
                .entitledDays(new BigDecimal("21.00")).accruedDays(new BigDecimal("21.00"))
                .compOffDays(BigDecimal.ZERO).usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).carriedOverDays(BigDecimal.ZERO)
                .build();

        when(userRepo.findById(hrAdmin.getId())).thenReturn(Optional.of(hrAdmin));
        when(leaveTypeRepo.findAllByIsActiveTrue()).thenReturn(List.of(annualType));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(directManager.getId(), annualType.getId(), LocalDate.now().getYear()))
                .thenReturn(Optional.of(bal));
        when(compOffRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(balanceRepo.save(any())).thenAnswer(i -> i.getArgument(0));

        CompOffResponse approved = compOffService.approveRequest(mgrClaim.getId(), null, hrAdmin.getId(), true);
        assertThat(approved.getStatus()).isEqualTo(CompOffStatus.APPROVED);
        assertThat(bal.getCompOffDays()).isEqualByComparingTo("2.00");
        assertThat(bal.getAccruedDays()).isEqualByComparingTo("21.00");

        // Second approval attempt after lock reads APPROVED and throws 409 conflict (IllegalStateException)
        assertThatThrownBy(() -> compOffService.approveRequest(mgrClaim.getId(), null, hrAdmin.getId(), true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already APPROVED");
        verify(compOffRepo, times(5)).findByIdWithLock(mgrClaim.getId());
    }

    @Test
    @DisplayName("S4: Monthly accrual caps accruedDays only and preserves compOffDays; no upfront+monthly double grant")
    void s4_monthlyAccrualPreservesCompOffAndDoesNotDoubleGrant() {
        LeavePolicy monthlyPolicy = LeavePolicy.builder()
                .id(UUID.randomUUID()).leaveType(annualType).policyName("Monthly Policy")
                .annualAllowance(new BigDecimal("21.00")).monthlyAccrualRate(new BigDecimal("1.75"))
                .effectiveYear(2026).isActive(true).build();

        // New balance for monthly-accruing policy starts at 0 upfront (no double grant)
        when(leaveTypeRepo.findAllByIsActiveTrue()).thenReturn(List.of(annualType));
        when(balanceRepo.existsByUserIdAndLeaveTypeIdAndYear(employee.getId(), annualType.getId(), 2026)).thenReturn(false);
        when(leavePolicyRepo.findByLeaveTypeIdAndEffectiveYearAndIsActiveTrue(annualType.getId(), 2026))
                .thenReturn(Optional.of(monthlyPolicy));
        when(balanceRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(balanceRepo.findByUserIdAndYear(employee.getId(), 2026)).thenReturn(List.of());
        leaveBalanceService.initializeBalancesForUser(employee, 2026);
        verify(balanceRepo).save(argThat(b -> b.getAccruedDays().compareTo(BigDecimal.ZERO) == 0));

        // Accrual run with 21 accrued + 14 compOff = 35 available must NOT reduce 35 -> 21
        LeaveBalance bal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(employee).leaveType(annualType).year(2026)
                .entitledDays(new BigDecimal("21.00")).accruedDays(new BigDecimal("20.00"))
                .compOffDays(new BigDecimal("14.00")).usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).carriedOverDays(BigDecimal.ZERO)
                .build();

        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(leavePolicyRepo.findAll()).thenReturn(List.of(monthlyPolicy));
        when(userRepo.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(employee)));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), 2026))
                .thenReturn(Optional.of(bal));
        when(txRepo.existsByLeaveBalanceIdAndTransactionTypeAndDescriptionLike(any(), any(), any())).thenReturn(false);

        BalanceAccrualEngine engine = new BalanceAccrualEngine(leavePolicyRepo, balanceRepo, txRepo, userRepo, transactionManager);
        engine.runAccrual(2026, 12, "TEST");

        assertThat(bal.getAccruedDays()).isEqualByComparingTo("21.00");
        assertThat(bal.getCompOffDays()).isEqualByComparingTo("14.00");
        assertThat(bal.getAvailableDays()).isEqualByComparingTo("35.00");
    }

    @Test
    @DisplayName("S5: HR Admin cannot self-approve leave or encashment; leave without manager routes to second HR Admin")
    void s5_hrAdminCannotSelfApproveLeaveOrEncashment() {
        LeaveRequest selfReq = LeaveRequest.builder()
                .id(UUID.randomUUID()).user(hrAdmin).leaveType(annualType)
                .startDate(LocalDate.now().plusDays(5)).endDate(LocalDate.now().plusDays(6))
                .totalDays(new BigDecimal("2.00")).status(LeaveRequestStatus.PENDING).build();
        when(leaveRequestRepo.findByIdWithLock(selfReq.getId())).thenReturn(Optional.of(selfReq));

        assertThatThrownBy(() -> leaveRequestService.approveRequest(selfReq.getId(), null, hrAdmin.getId(), true))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> leaveRequestService.rejectRequest(selfReq.getId(), null, hrAdmin.getId(), true))
                .isInstanceOf(AccessDeniedException.class);

        LeaveEncashmentRequest selfEncash = LeaveEncashmentRequest.builder()
                .id(UUID.randomUUID()).user(hrAdmin).leaveType(annualType)
                .daysRequested(new BigDecimal("2.00")).year(LocalDate.now().getYear()).status(EncashmentStatus.PENDING).build();
        when(encashmentRepo.findByIdWithLock(selfEncash.getId())).thenReturn(Optional.of(selfEncash));

        assertThatThrownBy(() -> encashmentService.approveRequest(selfEncash.getId(), null, hrAdmin.getId(), true))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> encashmentService.rejectRequest(selfEncash.getId(), null, hrAdmin.getId(), true))
                .isInstanceOf(AccessDeniedException.class);

        // Routing when HR Admin submits leave: routes to secondHrAdmin, never self
        LocalDate start = LocalDate.now().plusDays(10);
        LeaveBalance hrBal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(hrAdmin).leaveType(annualType).year(start.getYear())
                .accruedDays(new BigDecimal("21.00")).compOffDays(BigDecimal.ZERO).carriedOverDays(BigDecimal.ZERO)
                .usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();

        when(userRepo.findByIdWithLock(hrAdmin.getId())).thenReturn(Optional.of(hrAdmin));
        when(leaveTypeRepo.findById(annualType.getId())).thenReturn(Optional.of(annualType));
        when(holidayService.calculateWorkingDays(start, start)).thenReturn(1L);
        when(leaveRequestRepo.findOverlappingRequests(eq(hrAdmin.getId()), any(), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployeeAndType(eq(hrAdmin.getId()), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployee(eq(hrAdmin.getId()), any())).thenReturn(List.of());
        when(userRepo.findActiveByRoleName("HR_ADMIN")).thenReturn(List.of(hrAdmin, secondHrAdmin));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(hrAdmin.getId(), annualType.getId(), start.getYear()))
                .thenReturn(Optional.of(hrBal));
        when(leaveRequestRepo.save(any())).thenAnswer(i -> {
            LeaveRequest lr = i.getArgument(0);
            if (lr.getId() == null) lr.setId(UUID.randomUUID());
            return lr;
        });

        LeaveRequestResponse created = leaveRequestService.submitRequest(
                SubmitLeaveRequest.builder().leaveTypeId(annualType.getId()).startDate(start).endDate(start).reason("Break").build(),
                hrAdmin.getId(), true
        );
        assertThat(created.getApprovals()).hasSize(1);
        assertThat(created.getApprovals().get(0).getApproverId()).isEqualTo(secondHrAdmin.getId());
    }

    @Test
    @DisplayName("S6: Non-encashable leave rejected; encashment submission reserves pending balance")
    void s6_encashmentTypeEligibilityAndPendingHold() {
        when(userRepo.findById(employee.getId())).thenReturn(Optional.of(employee));
        when(leaveTypeRepo.findById(sickType.getId())).thenReturn(Optional.of(sickType));

        SubmitEncashmentRequest sickReq = SubmitEncashmentRequest.builder()
                .leaveTypeId(sickType.getId()).daysRequested(new BigDecimal("10.00")).reason("Cash out sick").build();
        assertThatThrownBy(() -> encashmentService.submitRequest(sickReq, employee.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not eligible for cash encashment");

        // Annual encashment reserves pendingDays so two 20-day requests against 21 days cannot both succeed
        int year = LocalDate.now().getYear();
        LeaveBalance bal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(employee).leaveType(annualType).year(year)
                .accruedDays(new BigDecimal("21.00")).compOffDays(BigDecimal.ZERO)
                .carriedOverDays(BigDecimal.ZERO).usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();

        when(leaveTypeRepo.findById(annualType.getId())).thenReturn(Optional.of(annualType));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), year))
                .thenReturn(Optional.of(bal));
        when(encashmentRepo.save(any())).thenAnswer(i -> {
            LeaveEncashmentRequest r = i.getArgument(0);
            if (r.getId() == null) r.setId(UUID.randomUUID());
            return r;
        });

        SubmitEncashmentRequest twentyDays = SubmitEncashmentRequest.builder()
                .leaveTypeId(annualType.getId()).daysRequested(new BigDecimal("20.00")).reason("First payout").build();
        encashmentService.submitRequest(twentyDays, employee.getId());
        assertThat(bal.getPendingDays()).isEqualByComparingTo("20.00");
        assertThat(bal.getAvailableDays()).isEqualByComparingTo("1.00");

        assertThatThrownBy(() -> encashmentService.submitRequest(twentyDays, employee.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Insufficient available balance");
    }

    @Test
    @DisplayName("S7: Leave submission acquires per-user lock before overlap and balance checks")
    void s7_leaveSubmissionAcquiresUserLockFirst() {
        LocalDate start = LocalDate.now().plusDays(12);
        LeaveBalance bal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(employee).leaveType(annualType).year(start.getYear())
                .accruedDays(new BigDecimal("21.00")).compOffDays(BigDecimal.ZERO).carriedOverDays(BigDecimal.ZERO)
                .usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();

        when(userRepo.findByIdWithLock(employee.getId())).thenReturn(Optional.of(employee));
        when(leaveTypeRepo.findById(annualType.getId())).thenReturn(Optional.of(annualType));
        when(holidayService.calculateWorkingDays(start, start)).thenReturn(1L);
        when(leaveRequestRepo.findOverlappingRequests(eq(employee.getId()), any(), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployeeAndType(eq(employee.getId()), any(), any()))
                .thenReturn(List.of(ReportingHierarchy.builder().employee(employee).manager(directManager).isActive(true).build()));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), start.getYear()))
                .thenReturn(Optional.of(bal));
        when(leaveRequestRepo.save(any())).thenAnswer(i -> {
            LeaveRequest lr = i.getArgument(0);
            if (lr.getId() == null) lr.setId(UUID.randomUUID());
            return lr;
        });

        leaveRequestService.submitRequest(
                SubmitLeaveRequest.builder().leaveTypeId(annualType.getId()).startDate(start).endDate(start).reason("Trip").build(),
                employee.getId(), false
        );

        InOrder inOrder = inOrder(userRepo, leaveRequestRepo, balanceRepo);
        inOrder.verify(userRepo).findByIdWithLock(employee.getId());
        inOrder.verify(leaveRequestRepo).findOverlappingRequests(eq(employee.getId()), any(), any(), any());
        inOrder.verify(balanceRepo).findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), start.getYear());
    }

    @Test
    @DisplayName("S8: Cross-department queries blocked, colleague details masked as Away, and ticket leave linking restricted to own leave")
    void s8_leavePrivacyAndTicketLinkOwnership() {
        User colleague = User.builder()
                .id(UUID.randomUUID()).firstName("Colleague").lastName("Bob").email("bob@org.local")
                .department(itDept).status("ACTIVE").build();
        LeaveRequest colleagueSick = LeaveRequest.builder()
                .id(UUID.randomUUID()).user(colleague).leaveType(sickType)
                .startDate(LocalDate.now().plusDays(1)).endDate(LocalDate.now().plusDays(3))
                .totalDays(new BigDecimal("3.00")).status(LeaveRequestStatus.APPROVED).reason("Surgery recovery").build();

        when(userRepo.findById(employee.getId())).thenReturn(Optional.of(employee));

        // Cross-department overlap/capacity blocked
        assertThatThrownBy(() -> leaveRequestService.getDepartmentOverlap(
                employee.getId(), LocalDate.now(), LocalDate.now().plusDays(10), hrDept.getId(), false, false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> leaveRequestService.getTeamCapacityHeatmap(
                employee.getId(), LocalDate.now(), LocalDate.now().plusDays(5), hrDept.getId(), false, false))
                .isInstanceOf(AccessDeniedException.class);

        // Same-department overlap masks colleague name, email, and leave type to "Away" for non-managers
        when(leaveRequestRepo.findOverlappingDepartmentRequests(eq(itDept.getId()), any(), any(), any()))
                .thenReturn(List.of(colleagueSick));
        List<DepartmentOverlapResponse> overlaps = leaveRequestService.getDepartmentOverlap(
                employee.getId(), LocalDate.now(), LocalDate.now().plusDays(10), null, false, false);
        assertThat(overlaps).hasSize(1);
        assertThat(overlaps.get(0).getLeaveTypeName()).isEqualTo("Away");
        assertThat(overlaps.get(0).getEmployeeName()).isEqualTo("Colleague");
        assertThat(overlaps.get(0).getEmployeeEmail()).isNull();

        // Department ICS masks details for non-managers
        when(leaveRequestRepo.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(colleagueSick));
        String ics = calendarService.generateIcsForDepartment(itDept.getId(), employee.getId(), false, false);
        assertThat(ics).contains("SUMMARY:Team Member - Away");
        assertThat(ics).doesNotContain("Sick Leave").doesNotContain("Colleague Bob").doesNotContain("Surgery recovery");

        // Linking a colleague's leave request to own ticket is forbidden
        TicketCategory cat = TicketCategory.builder().id(UUID.randomUUID()).name("HR").code("HR").defaultPriority(TicketPriority.LOW).isActive(true).build();
        SupportQueue queue = SupportQueue.builder().id(UUID.randomUUID()).name("Tier 1 Support").isActive(true).build();
        when(categoryRepo.findById(cat.getId())).thenReturn(Optional.of(cat));
        when(queueRepo.findByName("Tier 1 Support")).thenReturn(Optional.of(queue));
        when(slaPolicyRepo.findByPriorityAndIsActiveTrue(any())).thenReturn(Optional.empty());
        when(leaveRequestRepo.findById(colleagueSick.getId())).thenReturn(Optional.of(colleagueSick));

        CreateTicketRequest ticketReq = new CreateTicketRequest();
        ticketReq.setTitle("Test");
        ticketReq.setDescription("Attempt linking colleague leave");
        ticketReq.setCategoryId(cat.getId());
        ticketReq.setLeaveRequestId(colleagueSick.getId());

        assertThatThrownBy(() -> ticketService.createTicket(ticketReq, employee.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("S9 & S10: Spoofed X-Forwarded-For ignored; IP+account progressive backoff does not lock out real user at another IP")
    void s9s10_spoofedXffIgnoredAndBackoffScopedToIpAndAccount() throws Exception {
        AuthController controller = new AuthController(authService);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        when(userRepo.findAllByEmailIgnoreCase("emp@org.local")).thenReturn(List.of(employee));
        when(refreshTokenService.createRefreshToken(employee))
                .thenReturn(new RefreshTokenService.TokenPair("rt", new RefreshToken()));

        // 5 failed logins from attacker IP 127.0.0.1 trigger 429 on 6th attempt
        String badBody = "{\"email\":\"emp@org.local\",\"password\":\"WrongPass1!\"}";
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .with(req -> { req.setRemoteAddr("198.51.100.10"); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(badBody))
                    .andExpect(status().isUnauthorized());
        }

        // Spoofed X-Forwarded-For MUST NOT turn 429 into 200/401
        String goodBody = "{\"email\":\"emp@org.local\",\"password\":\"Secret123!\"}";
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr("198.51.100.10"); return req; })
                        .header("X-Forwarded-For", "203.0.113.99")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(goodBody))
                .andExpect(status().isTooManyRequests());

        // Legitimate user at a different IP succeeds immediately with correct password (S10)
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr("203.0.113.50"); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(goodBody))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("S11: Access token stops working immediately after password reset or change")
    void s11_oldAccessTokenRejectedAfterPasswordResetOrChange() throws Exception {
        String oldToken = jwtService.generateAccessToken(
                employee.getId(), employee.getEmail(), employee.getFullName(),
                List.of("EMPLOYEE"), List.of(), employee.getTokenVersion()
        );

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, userRepo);
        when(userRepo.findById(employee.getId())).thenReturn(Optional.of(employee));

        // Before reset: tokenVersion 0 matches -> authenticated
        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.addHeader("Authorization", "Bearer " + oldToken);
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        FilterChain chain1 = mock(FilterChain.class);
        filter.doFilter(req1, res1, chain1);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();

        // Admin resets password -> tokenVersion increments to 1
        userService.resetUserPassword(employee.getId(), "NewStrongPass1!", hrAdmin.getId());
        assertThat(employee.getTokenVersion()).isEqualTo(1);

        // Old token now fails validation in filter
        SecurityContextHolder.clearContext();
        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.addHeader("Authorization", "Bearer " + oldToken);
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        FilterChain chain2 = mock(FilterChain.class);
        filter.doFilter(req2, res2, chain2);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // Self-service password change also increments tokenVersion
        ChangePasswordRequest changeReq = new ChangePasswordRequest();
        changeReq.setCurrentPassword("NewStrongPass1!");
        changeReq.setNewPassword("EvenNewerPass2!");
        authService.changePassword(employee.getId(), changeReq, "127.0.0.1");
        assertThat(employee.getTokenVersion()).isEqualTo(2);
    }

    @Test
    @DisplayName("S12: Leave attachment rejects arbitrary URLs and accepts only uploaded files owned by caller")
    void s12_leaveAttachmentAcceptsOnlyUploadedSystemFiles() throws Exception {
        LocalDate start = LocalDate.now().plusDays(15);
        LeaveBalance bal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(employee).leaveType(annualType).year(start.getYear())
                .accruedDays(new BigDecimal("21.00")).compOffDays(BigDecimal.ZERO).carriedOverDays(BigDecimal.ZERO)
                .usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();

        when(userRepo.findByIdWithLock(employee.getId())).thenReturn(Optional.of(employee));

        // 1. External phishing URL rejected
        SubmitLeaveRequest phishingReq = SubmitLeaveRequest.builder()
                .leaveTypeId(annualType.getId()).startDate(start).endDate(start)
                .reason("Medical").attachmentUrl("https://evil.example/phish.pdf").build();
        assertThatThrownBy(() -> leaveRequestService.submitRequest(phishingReq, employee.getId(), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("external URLs");

        // 2. Non-existent or other user's file ID rejected
        SubmitLeaveRequest otherUserReq = SubmitLeaveRequest.builder()
                .leaveTypeId(annualType.getId()).startDate(start).endDate(start)
                .reason("Medical").attachmentUrl(hrAdmin.getId() + "_" + UUID.randomUUID() + "_note.pdf").build();
        assertThatThrownBy(() -> leaveRequestService.submitRequest(otherUserReq, employee.getId(), false))
                .isInstanceOf(AccessDeniedException.class);

        // 3. Real uploaded file succeeds
        MockMultipartFile validPdf = new MockMultipartFile("file", "cert.pdf", "application/pdf", "%PDF-1.7\n1 0 obj\n".getBytes());
        String uploadedRef = leaveRequestService.uploadAttachmentFile(validPdf, employee.getId());

        when(leaveTypeRepo.findById(annualType.getId())).thenReturn(Optional.of(annualType));
        when(holidayService.calculateWorkingDays(start, start)).thenReturn(1L);
        when(leaveRequestRepo.findOverlappingRequests(eq(employee.getId()), any(), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployeeAndType(eq(employee.getId()), any(), any()))
                .thenReturn(List.of(ReportingHierarchy.builder().employee(employee).manager(directManager).isActive(true).build()));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), start.getYear()))
                .thenReturn(Optional.of(bal));
        when(leaveRequestRepo.save(any())).thenAnswer(i -> {
            LeaveRequest lr = i.getArgument(0);
            if (lr.getId() == null) lr.setId(UUID.randomUUID());
            return lr;
        });

        SubmitLeaveRequest validReq = SubmitLeaveRequest.builder()
                .leaveTypeId(annualType.getId()).startDate(start).endDate(start)
                .reason("Medical").attachmentUrl(uploadedRef).build();
        LeaveRequestResponse saved = leaveRequestService.submitRequest(validReq, employee.getId(), false);
        assertThat(saved.getAttachmentUrl()).isEqualTo(uploadedRef);
    }
}
