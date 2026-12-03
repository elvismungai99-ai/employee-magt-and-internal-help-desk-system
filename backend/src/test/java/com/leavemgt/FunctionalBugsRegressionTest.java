package com.leavemgt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.leavemgt.auth.dto.RegisterRequest;
import com.leavemgt.auth.service.AuthService;
import com.leavemgt.common.exception.GlobalExceptionHandler;
import com.leavemgt.common.exception.RateLimitExceededException;
import com.leavemgt.common.security.JwtService;
import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.helpdesk.controller.TicketController;
import com.leavemgt.helpdesk.dto.CreateTicketRequest;
import com.leavemgt.helpdesk.dto.SubmitCsatRequest;
import com.leavemgt.helpdesk.dto.TicketResponse;
import com.leavemgt.helpdesk.entity.*;
import com.leavemgt.helpdesk.repository.*;
import com.leavemgt.helpdesk.service.HelpdeskTaxonomyService;
import com.leavemgt.helpdesk.service.TicketService;
import com.leavemgt.identity.controller.UserController;
import com.leavemgt.identity.dto.ColleagueSummaryResponse;
import com.leavemgt.identity.dto.CreateUserRequest;
import com.leavemgt.identity.entity.Department;
import com.leavemgt.identity.entity.RefreshToken;
import com.leavemgt.identity.entity.Role;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.*;
import com.leavemgt.identity.service.UserService;
import com.leavemgt.leave.dto.ApprovalDecisionRequest;
import com.leavemgt.leave.dto.LeaveRequestResponse;
import com.leavemgt.leave.dto.SubmitCompOffRequest;
import com.leavemgt.leave.dto.SubmitLeaveRequest;
import com.leavemgt.leave.entity.*;
import com.leavemgt.leave.repository.*;
import com.leavemgt.leave.service.CompOffService;
import com.leavemgt.leave.service.HolidayService;
import com.leavemgt.leave.service.LeaveBalanceService;
import com.leavemgt.leave.service.LeaveRequestService;
import com.leavemgt.platform.controller.NotificationController;
import com.leavemgt.platform.entity.EventOutbox;
import com.leavemgt.platform.entity.Notification;
import com.leavemgt.platform.entity.NotificationChannel;
import com.leavemgt.platform.entity.NotificationStatus;
import com.leavemgt.platform.entity.OutboxStatus;
import com.leavemgt.platform.handler.OooSyncHandler;
import com.leavemgt.platform.repository.NotificationRepository;
import com.leavemgt.platform.service.EventPublisherService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FunctionalBugsRegressionTest {

    @TempDir
    Path tempDir;

    private LeaveRequestRepository leaveRequestRepo;
    private LeaveApprovalRepository leaveApprovalRepo;
    private LeaveBalanceRepository balanceRepo;
    private LeaveTypeRepository leaveTypeRepo;
    private BalanceTransactionRepository txRepo;
    private ReportingHierarchyRepository hierarchyRepo;
    private UserRepository userRepo;
    private EventPublisherService eventPublisherService;
    private LeaveBalanceService leaveBalanceService;
    private CompOffRequestRepository compOffRepo;
    private HolidayService holidayService;
    private LeaveRequestService leaveRequestService;
    private CompOffService compOffService;

    private TicketRepository ticketRepo;
    private TicketCommentRepository commentRepo;
    private TicketAttachmentRepository attachmentRepo;
    private TicketRoutingHistoryRepository historyRepo;
    private TicketCategoryRepository categoryRepo;
    private SupportQueueRepository queueRepo;
    private QueueMemberRepository queueMemberRepo;
    private SlaPolicyRepository slaPolicyRepo;
    private TicketService ticketService;

    private User employee;
    private User manager;
    private User hrAdmin;
    private User agent;
    private User validDelegate;
    private User nonQueueDelegate;
    private Department itDept;
    private LeaveType annualType;
    private LeaveType sickType;

    @BeforeEach
    void setUp() {
        leaveRequestRepo = mock(LeaveRequestRepository.class);
        leaveApprovalRepo = mock(LeaveApprovalRepository.class);
        balanceRepo = mock(LeaveBalanceRepository.class);
        leaveTypeRepo = mock(LeaveTypeRepository.class);
        txRepo = mock(BalanceTransactionRepository.class);
        hierarchyRepo = mock(ReportingHierarchyRepository.class);
        userRepo = mock(UserRepository.class);
        eventPublisherService = mock(EventPublisherService.class);
        leaveBalanceService = mock(LeaveBalanceService.class);
        compOffRepo = mock(CompOffRequestRepository.class);
        holidayService = new HolidayService();

        leaveRequestService = new LeaveRequestService(
                leaveRequestRepo, leaveApprovalRepo, balanceRepo, leaveTypeRepo,
                txRepo, hierarchyRepo, userRepo, eventPublisherService, holidayService, leaveBalanceService
        );
        ReflectionTestUtils.setField(leaveRequestService, "attachmentStorageDir", tempDir.toString());

        compOffService = new CompOffService(
                compOffRepo, balanceRepo, leaveTypeRepo, txRepo, userRepo, hierarchyRepo, leaveBalanceService
        );
        ReflectionTestUtils.setField(compOffService, "holidayService", holidayService);
        ReflectionTestUtils.setField(compOffService, "appTimezone", "Africa/Nairobi");

        ticketRepo = mock(TicketRepository.class);
        commentRepo = mock(TicketCommentRepository.class);
        attachmentRepo = mock(TicketAttachmentRepository.class);
        historyRepo = mock(TicketRoutingHistoryRepository.class);
        categoryRepo = mock(TicketCategoryRepository.class);
        queueRepo = mock(SupportQueueRepository.class);
        queueMemberRepo = mock(QueueMemberRepository.class);
        slaPolicyRepo = mock(SlaPolicyRepository.class);

        ticketService = new TicketService(
                ticketRepo, commentRepo, attachmentRepo, historyRepo,
                categoryRepo, queueRepo, queueMemberRepo, slaPolicyRepo, userRepo, leaveRequestRepo
        );
        ReflectionTestUtils.setField(ticketService, "holidayService", holidayService);
        ReflectionTestUtils.setField(ticketService, "appTimezone", "Africa/Nairobi");

        itDept = Department.builder().id(UUID.randomUUID()).name("Engineering").code("ENG").build();

        Role empRole = Role.builder().id(UUID.randomUUID()).name("EMPLOYEE").build();
        Role mgrRole = Role.builder().id(UUID.randomUUID()).name("LINE_MANAGER").build();
        Role hrRole = Role.builder().id(UUID.randomUUID()).name("HR_ADMIN").build();
        Role agentRole = Role.builder().id(UUID.randomUUID()).name("SUPPORT_AGENT").build();

        employee = User.builder().id(UUID.randomUUID()).email("emp@company.com")
                .firstName("Jane").lastName("Doe").employeeCode("EMP-100").jobTitle("Analyst")
                .department(itDept).status("ACTIVE").roles(Set.of(empRole)).build();
        manager = User.builder().id(UUID.randomUUID()).email("mgr@company.com")
                .firstName("Mark").lastName("Boss").status("ACTIVE").roles(Set.of(mgrRole)).build();
        hrAdmin = User.builder().id(UUID.randomUUID()).email("hr@company.com")
                .firstName("Helen").lastName("Admin").status("ACTIVE").roles(Set.of(hrRole)).build();
        agent = User.builder().id(UUID.randomUUID()).email("agent@company.com")
                .firstName("Sara").lastName("Support").status("ACTIVE").roles(Set.of(agentRole)).build();
        validDelegate = User.builder().id(UUID.randomUUID()).email("del1@company.com")
                .firstName("Dan").lastName("InQueue").status("ACTIVE").roles(Set.of(agentRole)).build();
        nonQueueDelegate = User.builder().id(UUID.randomUUID()).email("del2@company.com")
                .firstName("Nora").lastName("OutOfQueue").status("ACTIVE").roles(Set.of(agentRole)).build();

        annualType = LeaveType.builder().id(UUID.randomUUID()).code("ANNUAL").name("Annual Leave")
                .requiresAttachment(false).isEncashable(true).isPaid(true).isActive(true).build();
        sickType = LeaveType.builder().id(UUID.randomUUID()).code("SICK").name("Sick Leave")
                .requiresAttachment(true).isEncashable(false).isPaid(true).isActive(true).build();
    }

    @Test
    @DisplayName("F1: Future leave preserves agent tickets; start-date sweep checks delegate queue membership")
    void f1_oooHandoverRunsOnStartDateAndChecksDelegateQueueMembership() throws Exception {
        OutOfOfficeRecordRepository oooRepo = mock(OutOfOfficeRecordRepository.class);
        OooSyncHandler handler = new OooSyncHandler(
                oooRepo, leaveRequestRepo, userRepo, ticketRepo, historyRepo, eventPublisherService, new ObjectMapper()
        );
        ReflectionTestUtils.setField(handler, "queueMemberRepository", queueMemberRepo);
        ReflectionTestUtils.setField(handler, "appTimezone", "Africa/Nairobi");

        SupportQueue networkQueue = SupportQueue.builder().id(UUID.randomUUID()).name("IT Networks").isActive(true).build();
        Ticket ticket1 = Ticket.builder().id(UUID.randomUUID()).ticketNumber("TICK-1001")
                .requester(employee).queue(networkQueue).assignedAgent(agent).status(TicketStatus.ASSIGNED).build();

        LocalDate futureStart = LocalDate.now().plusMonths(3);
        LeaveRequest futureLeave = LeaveRequest.builder().id(UUID.randomUUID()).user(agent)
                .startDate(futureStart).endDate(futureStart.plusDays(3)).build();
        EventOutbox futureEvent = EventOutbox.builder().id(UUID.randomUUID()).eventType("LeaveApproved")
                .status(OutboxStatus.PENDING)
                .payload(new ObjectMapper().writeValueAsString(Map.of(
                        "employeeId", agent.getId().toString(),
                        "leaveRequestId", futureLeave.getId().toString(),
                        "startDate", futureStart.toString(),
                        "endDate", futureStart.plusDays(3).toString()
                ))).build();

        when(oooRepo.existsBySourceEventId(futureEvent.getId())).thenReturn(false);
        when(leaveRequestRepo.findById(futureLeave.getId())).thenReturn(Optional.of(futureLeave));
        when(userRepo.findById(agent.getId())).thenReturn(Optional.of(agent));

        handler.handle(futureEvent);
        // Future leave creates OutOfOfficeRecord but must NOT touch agent tickets early
        verify(oooRepo).save(any(OutOfOfficeRecord.class));
        verify(ticketRepo, never()).findOpenTicketsByAssignedAgentId(any(), any());
        assertThat(ticket1.getAssignedAgent()).isEqualTo(agent);

        // Now test sweepActiveOooRecords: non-queue delegate is skipped (returns to triage)
        LocalDate today = LocalDate.now();
        OutOfOfficeRecord activeWithBadDelegate = OutOfOfficeRecord.builder()
                .id(UUID.randomUUID()).leaveRequest(futureLeave).user(agent).delegate(nonQueueDelegate)
                .startDate(today).endDate(today.plusDays(2)).syncStatus(OooSyncStatus.SYNCED).build();

        when(oooRepo.findBySyncStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                OooSyncStatus.SYNCED, today, today)).thenReturn(List.of(activeWithBadDelegate));
        when(ticketRepo.findOpenTicketsByAssignedAgentId(eq(agent.getId()), any())).thenReturn(List.of(ticket1));
        when(oooRepo.isUserCurrentlyOoo(eq(nonQueueDelegate.getId()), eq(OooSyncStatus.SYNCED), any())).thenReturn(false);
        when(queueMemberRepo.isAgentActiveInQueue(networkQueue.getId(), nonQueueDelegate.getId())).thenReturn(false);

        int count = handler.sweepActiveOooRecords();
        assertThat(count).isEqualTo(1);
        assertThat(ticket1.getAssignedAgent()).isNull();
        assertThat(ticket1.getStatus()).isEqualTo(TicketStatus.TRIAGED);

        // And delegate who IS in the queue receives the ticket
        ticket1.setAssignedAgent(agent);
        ticket1.setStatus(TicketStatus.ASSIGNED);
        OutOfOfficeRecord activeWithValidDelegate = OutOfOfficeRecord.builder()
                .id(UUID.randomUUID()).leaveRequest(futureLeave).user(agent).delegate(validDelegate)
                .startDate(today).endDate(today.plusDays(2)).syncStatus(OooSyncStatus.SYNCED).build();
        when(oooRepo.findBySyncStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                OooSyncStatus.SYNCED, today, today)).thenReturn(List.of(activeWithValidDelegate));
        when(oooRepo.isUserCurrentlyOoo(eq(validDelegate.getId()), eq(OooSyncStatus.SYNCED), any())).thenReturn(false);
        when(queueMemberRepo.isAgentActiveInQueue(networkQueue.getId(), validDelegate.getId())).thenReturn(true);

        handler.sweepActiveOooRecords();
        assertThat(ticket1.getAssignedAgent()).isEqualTo(validDelegate);
        assertThat(ticket1.getStatus()).isEqualTo(TicketStatus.ASSIGNED);
    }

    @Test
    @DisplayName("F3: requiresAttachment enforced and document fields persisted on LeaveRequest")
    void f3_requiredAttachmentEnforcedAndDocumentFieldsStored() throws Exception {
        LocalDate start = LocalDate.now().plusDays(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        while (!holidayService.isWorkingDay(start)) {
            start = start.plusDays(1);
        }

        when(userRepo.findByIdWithLock(employee.getId())).thenReturn(Optional.of(employee));
        when(leaveTypeRepo.findById(sickType.getId())).thenReturn(Optional.of(sickType));

        SubmitLeaveRequest missingAttachmentReq = SubmitLeaveRequest.builder()
                .leaveTypeId(sickType.getId()).startDate(start).endDate(start).reason("Flu")
                .build();

        assertThatThrownBy(() -> leaveRequestService.submitRequest(missingAttachmentReq, employee.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("supporting document attachment is required");

        // Now store a real attachment under attachmentStorageDir with owner prefix and pass document metadata
        String filename = employee.getId() + "_" + UUID.randomUUID() + "_cert.pdf";
        Files.writeString(tempDir.resolve(filename), "%PDF-1.4 cert");

        LeaveBalance sickBal = LeaveBalance.builder().id(UUID.randomUUID()).user(employee).leaveType(sickType)
                .year(start.getYear()).accruedDays(new BigDecimal("14.00")).compOffDays(BigDecimal.ZERO)
                .carriedOverDays(BigDecimal.ZERO).usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();

        when(leaveRequestRepo.findOverlappingRequests(eq(employee.getId()), any(), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployeeAndType(eq(employee.getId()), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployee(eq(employee.getId()), any())).thenReturn(List.of());
        when(userRepo.findActiveByRoleName("HR_ADMIN")).thenReturn(List.of(hrAdmin));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), sickType.getId(), start.getYear()))
                .thenReturn(Optional.of(sickBal));
        when(leaveRequestRepo.save(any())).thenAnswer(i -> {
            LeaveRequest lr = i.getArgument(0);
            lr.setId(UUID.randomUUID());
            return lr;
        });

        LocalDate certDate = LocalDate.now().minusDays(1);
        SubmitLeaveRequest validReq = SubmitLeaveRequest.builder()
                .leaveTypeId(sickType.getId()).startDate(start).endDate(start).reason("Medical leave")
                .attachmentUrl("/api/leave/requests/attachments/" + filename)
                .documentType("MEDICAL_CERTIFICATE")
                .documentNumber("MC-2026-8891")
                .medicalCertIssueDate(certDate)
                .build();

        LeaveRequestResponse resp = leaveRequestService.submitRequest(validReq, employee.getId());
        assertThat(resp.getDocumentType()).isEqualTo("MEDICAL_CERTIFICATE");
        assertThat(resp.getDocumentNumber()).isEqualTo("MC-2026-8891");
        assertThat(resp.getMedicalCertIssueDate()).isEqualTo(certDate);
    }

    @Test
    @DisplayName("F4: Year-end leave (30 Dec 2026 to 6 Jan 2027) splits days strictly by calendar year")
    void f4_yearEndLeaveSplitsChargeAcrossCalendarYears() {
        LocalDate dec30 = LocalDate.of(2026, 12, 30); // Wed + Thu (2 working days in 2026)
        LocalDate jan6 = LocalDate.of(2027, 1, 6);    // Jan 1 holiday + Jan 2/3 weekend + Mon-Wed (3 working days in 2027)

        LeaveBalance bal2026 = LeaveBalance.builder().id(UUID.randomUUID()).user(employee).leaveType(annualType)
                .year(2026).accruedDays(new BigDecimal("10.00")).compOffDays(BigDecimal.ZERO)
                .carriedOverDays(BigDecimal.ZERO).usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();
        LeaveBalance bal2027 = LeaveBalance.builder().id(UUID.randomUUID()).user(employee).leaveType(annualType)
                .year(2027).accruedDays(new BigDecimal("21.00")).compOffDays(BigDecimal.ZERO)
                .carriedOverDays(BigDecimal.ZERO).usedDays(BigDecimal.ZERO).pendingDays(BigDecimal.ZERO).build();

        when(userRepo.findByIdWithLock(employee.getId())).thenReturn(Optional.of(employee));
        when(leaveTypeRepo.findById(annualType.getId())).thenReturn(Optional.of(annualType));
        when(leaveRequestRepo.findOverlappingRequests(eq(employee.getId()), any(), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployeeAndType(eq(employee.getId()), any(), any())).thenReturn(List.of());
        when(hierarchyRepo.findActiveHierarchyForEmployee(eq(employee.getId()), any())).thenReturn(List.of());
        when(userRepo.findActiveByRoleName("HR_ADMIN")).thenReturn(List.of(hrAdmin));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), 2026))
                .thenReturn(Optional.of(bal2026));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYearWithLock(employee.getId(), annualType.getId(), 2027))
                .thenReturn(Optional.of(bal2027));

        final LeaveRequest[] savedHolder = new LeaveRequest[1];
        when(leaveRequestRepo.save(any())).thenAnswer(i -> {
            LeaveRequest lr = i.getArgument(0);
            if (lr.getId() == null) lr.setId(UUID.randomUUID());
            savedHolder[0] = lr;
            return lr;
        });

        SubmitLeaveRequest yearEndReq = SubmitLeaveRequest.builder()
                .leaveTypeId(annualType.getId()).startDate(dec30).endDate(jan6).reason("Year end holiday").build();
        LeaveRequestResponse submitResp = leaveRequestService.submitRequest(yearEndReq, employee.getId());

        assertThat(submitResp.getTotalDays()).isEqualByComparingTo("5.00");
        assertThat(bal2026.getPendingDays()).isEqualByComparingTo("2.00");
        assertThat(bal2027.getPendingDays()).isEqualByComparingTo("3.00");

        LeaveApproval pendingApproval = LeaveApproval.builder().id(UUID.randomUUID())
                .leaveRequest(savedHolder[0]).approver(hrAdmin).stepOrder(1).status(ApprovalStatus.PENDING).build();
        when(leaveRequestRepo.findByIdWithLock(savedHolder[0].getId())).thenReturn(Optional.of(savedHolder[0]));
        when(userRepo.findById(hrAdmin.getId())).thenReturn(Optional.of(hrAdmin));
        when(leaveApprovalRepo.findByLeaveRequestId(savedHolder[0].getId()))
                .thenReturn(List.of(pendingApproval));

        leaveRequestService.approveRequest(savedHolder[0].getId(),
                ApprovalDecisionRequest.builder().comments("Approved").build(), hrAdmin.getId(), true);

        assertThat(bal2026.getPendingDays()).isEqualByComparingTo("0.00");
        assertThat(bal2026.getUsedDays()).isEqualByComparingTo("2.00");
        assertThat(bal2027.getPendingDays()).isEqualByComparingTo("0.00");
        assertThat(bal2027.getUsedDays()).isEqualByComparingTo("3.00");
    }

    @Test
    @DisplayName("F5: Ticket routing uses category defaultQueue and agent creation assigns selected queues")
    void f5_ticketRoutingUsesCategoryDefaultQueueAndAgentGetsQueues() {
        SupportQueue networksQueue = SupportQueue.builder().id(UUID.randomUUID())
                .name("IT Networks & Infrastructure").isActive(true).build();
        TicketCategory networkCat = TicketCategory.builder().id(UUID.randomUUID())
                .code("NETWORK").name("Network & VPN").defaultPriority(TicketPriority.HIGH)
                .defaultQueue(networksQueue).isActive(true).build();

        when(userRepo.findById(employee.getId())).thenReturn(Optional.of(employee));
        when(categoryRepo.findById(networkCat.getId())).thenReturn(Optional.of(networkCat));
        when(slaPolicyRepo.findByPriorityAndIsActiveTrue(TicketPriority.HIGH)).thenReturn(Optional.empty());
        when(ticketRepo.generateNextTicketNumber()).thenReturn("TICK-2001");
        when(ticketRepo.save(any())).thenAnswer(i -> {
            Ticket t = i.getArgument(0);
            t.setId(UUID.randomUUID());
            return t;
        });

        CreateTicketRequest req = CreateTicketRequest.builder()
                .categoryId(networkCat.getId()).title("VPN down").description("Cannot connect").build();
        TicketResponse resp = ticketService.createTicket(req, employee.getId());
        assertThat(resp.getQueueId()).isEqualTo(networksQueue.getId());
        assertThat(resp.getQueueName()).isEqualTo("IT Networks & Infrastructure");

        // Admin agent creation enrolls agent in queueIds
        HelpdeskTaxonomyService taxonomyService = mock(HelpdeskTaxonomyService.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        DepartmentRepository deptRepo = mock(DepartmentRepository.class);
        LoginRateLimiter rateLimiter = mock(LoginRateLimiter.class);
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        UserService userService = new UserService(
                userRepo, roleRepo, deptRepo, hierarchyRepo,
                new BCryptPasswordEncoder(4), leaveBalanceService, rateLimiter, refreshTokenService
        );
        ReflectionTestUtils.setField(userService, "helpdeskTaxonomyService", taxonomyService);

        Role agentRole = Role.builder().id(UUID.randomUUID()).name("SUPPORT_AGENT").build();
        when(userRepo.existsByEmailIgnoreCase("newagent@company.com")).thenReturn(false);
        when(roleRepo.findByName("SUPPORT_AGENT")).thenReturn(Optional.of(agentRole));
        when(deptRepo.findById(itDept.getId())).thenReturn(Optional.of(itDept));
        when(userRepo.count()).thenReturn(10L);
        when(userRepo.save(any())).thenAnswer(i -> {
            User u = i.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });

        CreateUserRequest createAgent = CreateUserRequest.builder()
                .firstName("Alex").lastName("Agent").email("newagent@company.com").password("StrongPass1!")
                .roleName("SUPPORT_AGENT").departmentId(itDept.getId())
                .queueIds(List.of(networksQueue.getId())).build();

        userService.createUserByAdmin(createAgent);
        verify(taxonomyService).addAgentToQueue(eq(networksQueue.getId()), any(UUID.class), eq(null));
    }

    @Test
    @DisplayName("F6: SLA hours run in Africa/Nairobi timezone (08:00-17:00) and skip public holidays")
    void f6_slaBusinessHoursRespectTimezoneAndPublicHolidays() {
        // 2026-04-30 13:30 UTC == 16:30+03:00 Nairobi (30 min left on Apr 30)
        // 2026-05-01 is Kenya Labour Day (Friday, skipped), May 2-3 Sat/Sun (skipped)
        // Remaining 90 min starts 2026-05-04 08:00+03:00 -> due 2026-05-04 09:30+03:00 == 06:30Z
        OffsetDateTime startUtc = OffsetDateTime.of(2026, 4, 30, 13, 30, 0, 0, ZoneOffset.UTC);
        OffsetDateTime due = ticketService.calculateBusinessHoursSlaDue(startUtc, 120);

        OffsetDateTime expectedUtc = OffsetDateTime.of(2026, 5, 4, 6, 30, 0, 0, ZoneOffset.UTC);
        assertThat(due.toInstant()).isEqualTo(expectedUtc.toInstant());
    }

    @Test
    @DisplayName("F7: Multi-tab concurrent refresh works inside 15s grace window; old token outside window triggers reuse revocation")
    void f7_refreshTokenGraceWindowPreventsMultiTabLogout() {
        RefreshTokenRepository refreshRepo = mock(RefreshTokenRepository.class);
        RefreshTokenService rts = new RefreshTokenService(refreshRepo);
        ReflectionTestUtils.setField(rts, "refreshTokenExpirationMs", 604800000L);
        ReflectionTestUtils.setField(rts, "refreshGracePeriodSeconds", 15L);

        RefreshToken oldToken = RefreshToken.builder()
                .id(UUID.randomUUID()).user(employee).tokenHash(rts.hashToken("tab1-raw-token"))
                .expiresAt(OffsetDateTime.now().plusDays(7))
                .revokedAt(OffsetDateTime.now().minusSeconds(2))
                .replacedByTokenHash("replacement-hash").build();

        when(refreshRepo.findByTokenHash(oldToken.getTokenHash())).thenReturn(Optional.of(oldToken));
        when(refreshRepo.save(any())).thenAnswer(i -> i.getArgument(0));

        // Tab 2 arrives 2 seconds later -> accepted within 15s grace window, no session nuke
        Optional<RefreshToken> graceValid = rts.validateRefreshToken("tab1-raw-token");
        assertThat(graceValid).isPresent();
        verify(refreshRepo, never()).revokeAllActiveByUserId(any(), any());

        // Rotating inside grace preserves original revokedAt
        OffsetDateTime originalRevokedAt = oldToken.getRevokedAt();
        rts.rotateRefreshToken(oldToken);
        assertThat(oldToken.getRevokedAt()).isEqualTo(originalRevokedAt);

        // Token replayed 60 seconds later (outside grace window) revokes all user sessions
        oldToken.setRevokedAt(OffsetDateTime.now().minusSeconds(60));
        assertThat(rts.validateRefreshToken("tab1-raw-token")).isEmpty();
        verify(refreshRepo).revokeAllActiveByUserId(eq(employee.getId()), any());

        // Explicit logout clears replacedByTokenHash so even a recently rotated token cannot reuse grace window
        oldToken.setRevokedAt(OffsetDateTime.now().minusSeconds(2));
        oldToken.setReplacedByTokenHash("replacement-hash");
        assertThat(rts.revokeToken("tab1-raw-token")).isTrue();
        assertThat(oldToken.getReplacedByTokenHash()).isNull();
        assertThat(rts.validateRefreshToken("tab1-raw-token")).isEmpty();
    }

    @Test
    @DisplayName("F8: Successful sign-ups do not trip the 5-attempt failure lockout on an office IP")
    void f8_registrationRateLimiterOnlyLocksRepeatedFailures() {
        RoleRepository roleRepo = mock(RoleRepository.class);
        DepartmentRepository deptRepo = mock(DepartmentRepository.class);
        JwtService jwtService = mock(JwtService.class);
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        LoginRateLimiter rateLimiter = new LoginRateLimiter();
        ReflectionTestUtils.setField(rateLimiter, "maxEntries", 1000);
        ReflectionTestUtils.setField(rateLimiter, "maxFailedAttempts", 5);
        ReflectionTestUtils.setField(rateLimiter, "baseBackoffSeconds", 5L);
        ReflectionTestUtils.setField(rateLimiter, "lockoutDurationMinutes", 15);
        PasswordEncoder encoder = new BCryptPasswordEncoder(4);

        AuthService authService = new AuthService(
                userRepo, roleRepo, deptRepo, encoder, jwtService, refreshTokenService, rateLimiter, leaveBalanceService
        );
        ReflectionTestUtils.setField(authService, "maxRegistrationsPerIp", 100);
        ReflectionTestUtils.setField(authService, "requireRegistrationApproval", false);

        Role empRole = Role.builder().id(UUID.randomUUID()).name("EMPLOYEE").build();
        when(userRepo.count()).thenReturn(5L);
        when(userRepo.existsByEmailIgnoreCase(any())).thenReturn(false);
        when(roleRepo.findByName("EMPLOYEE")).thenReturn(Optional.of(empRole));
        when(userRepo.save(any())).thenAnswer(i -> i.getArgument(0));

        for (int i = 0; i < 12; i++) {
            RegisterRequest req = RegisterRequest.builder()
                    .firstName("User").lastName("Num" + i).email("office" + i + "@company.com")
                    .password("StrongPass1!").build();
            authService.register(req, "203.0.113.10");
        }

        // Duplicate email abuses (>5 failures) from an IP still block on reg-fail
        when(userRepo.existsByEmailIgnoreCase("dup@company.com")).thenReturn(true);
        for (int i = 0; i < 5; i++) {
            RegisterRequest dup = RegisterRequest.builder()
                    .firstName("Dup").lastName("User").email("dup@company.com").password("StrongPass1!").build();
            assertThatThrownBy(() -> authService.register(dup, "198.51.100.7"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        RegisterRequest sixth = RegisterRequest.builder()
                .firstName("Dup").lastName("User").email("dup@company.com").password("StrongPass1!").build();
        assertThatThrownBy(() -> authService.register(sixth, "198.51.100.7"))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    @DisplayName("F9: Ticket status skips are blocked; CLOSED sets closedAt; only requester may rate once")
    void f9_ticketStateTransitionsAndCsatRules() {
        SupportQueue queue = SupportQueue.builder().id(UUID.randomUUID()).name("Tier 1 Support").build();
        Ticket newTicket = Ticket.builder().id(UUID.randomUUID()).ticketNumber("TICK-9001")
                .requester(employee).queue(queue).assignedAgent(agent).status(TicketStatus.NEW).build();
        when(ticketRepo.findById(newTicket.getId())).thenReturn(Optional.of(newTicket));

        // NEW -> CLOSED blocked (invalid state skip)
        assertThatThrownBy(() -> ticketService.updateTicketStatus(newTicket.getId(), TicketStatus.CLOSED, agent.getId(), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid ticket status transition");
        assertThat(newTicket.getClosedAt()).isNull();

        // RESOLVED -> CLOSED by agent is rejected (only requester or HR Admin may close)
        newTicket.setStatus(TicketStatus.RESOLVED);
        assertThatThrownBy(() -> ticketService.updateTicketStatus(newTicket.getId(), TicketStatus.CLOSED, agent.getId(), false))
                .isInstanceOf(AccessDeniedException.class);

        // RESOLVED -> CLOSED by requester sets closedAt
        when(ticketRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        TicketResponse closed = ticketService.updateTicketStatus(newTicket.getId(), TicketStatus.CLOSED, employee.getId(), false);
        assertThat(closed.getStatus()).isEqualTo(TicketStatus.CLOSED);
        assertThat(closed.getClosedAt()).isNotNull();

        // HR Admin cannot rate requester's ticket
        SubmitCsatRequest badRate = SubmitCsatRequest.builder().rating(1).feedback("Override").build();
        assertThatThrownBy(() -> ticketService.submitCsat(newTicket.getId(), badRate, hrAdmin.getId(), true))
                .isInstanceOf(AccessDeniedException.class);

        // Requester rates 5 stars, cannot overwrite afterwards
        SubmitCsatRequest goodRate = SubmitCsatRequest.builder().rating(5).feedback("Great").build();
        TicketResponse rated = ticketService.submitCsat(newTicket.getId(), goodRate, employee.getId(), false);
        assertThat(rated.getCsatRating()).isEqualTo(5);

        assertThatThrownBy(() -> ticketService.submitCsat(newTicket.getId(), badRate, employee.getId(), false))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("F10: Server-side validation gaps closed (self-manager, weak password, bad comp-off dates, missing file 404, reject reason)")
    void f10_serverValidationGapsClosed() {
        // 1. Self-manager rejected
        UserService userService = new UserService(
                userRepo, mock(RoleRepository.class), mock(DepartmentRepository.class), hierarchyRepo,
                new BCryptPasswordEncoder(4), leaveBalanceService, mock(LoginRateLimiter.class), mock(RefreshTokenService.class)
        );
        assertThatThrownBy(() -> userService.assignManager(employee.getId(), employee.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("own manager");

        // 2. Weak password '12345678' rejected by @StrongPassword validator
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        RegisterRequest weakReg = RegisterRequest.builder()
                .firstName("Test").lastName("User").email("weak@company.com").password("12345678").build();
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(weakReg);
        assertThat(violations).isNotEmpty();

        // 3. Comp-off rejected for 2020 and for an ordinary non-holiday Tuesday
        when(userRepo.findById(employee.getId())).thenReturn(Optional.of(employee));
        SubmitCompOffRequest oldClaim = SubmitCompOffRequest.builder()
                .workedDate(LocalDate.of(2020, 6, 7)).daysEarned(BigDecimal.ONE).reason("Old Sunday").build();
        assertThatThrownBy(() -> compOffService.submitRequest(oldClaim, employee.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("90 days");

        LocalDate recentTuesday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.TUESDAY));
        while (!holidayService.isWorkingDay(recentTuesday)) {
            recentTuesday = recentTuesday.minusWeeks(1);
        }
        SubmitCompOffRequest tuesdayClaim = SubmitCompOffRequest.builder()
                .workedDate(recentTuesday).daysEarned(BigDecimal.ONE).reason("Ordinary Tuesday").build();
        assertThatThrownBy(() -> compOffService.submitRequest(tuesdayClaim, employee.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("weekends or official public holidays");

        // 4. Phantom ticket attachment returns EntityNotFoundException (404) instead of placeholder text
        Ticket ticket = Ticket.builder().id(UUID.randomUUID()).ticketNumber("TICK-777").requester(employee).build();
        TicketAttachment phantom = TicketAttachment.builder().id(UUID.randomUUID()).ticket(ticket)
                .fileName("ghost.pdf").filePath(tempDir.resolve("does-not-exist.pdf").toString()).build();
        when(ticketRepo.findById(ticket.getId())).thenReturn(Optional.of(ticket));
        when(attachmentRepo.findById(phantom.getId())).thenReturn(Optional.of(phantom));
        assertThatThrownBy(() -> ticketService.downloadAttachmentResource(ticket.getId(), phantom.getId(), employee.getId(), false, false))
                .isInstanceOf(EntityNotFoundException.class);

        // 5. Rejecting leave with blank/null reason rejected
        LeaveRequest pendingReq = LeaveRequest.builder().id(UUID.randomUUID()).user(employee)
                .leaveType(annualType).status(LeaveRequestStatus.PENDING).build();
        LeaveApproval pendingApp = LeaveApproval.builder().id(UUID.randomUUID())
                .leaveRequest(pendingReq).approver(manager).status(ApprovalStatus.PENDING).build();
        when(leaveRequestRepo.findByIdWithLock(pendingReq.getId())).thenReturn(Optional.of(pendingReq));
        when(userRepo.findById(manager.getId())).thenReturn(Optional.of(manager));
        when(leaveApprovalRepo.findByLeaveRequestId(pendingReq.getId()))
                .thenReturn(List.of(pendingApp));
        assertThatThrownBy(() -> leaveRequestService.rejectRequest(
                pendingReq.getId(), ApprovalDecisionRequest.builder().comments("   ").build(), manager.getId(), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason");
    }

    @Test
    @DisplayName("F11: Missing ticket returns 404, over-long title returns 400, unknown route maps to 404")
    void f11_httpStatusCodesForMissingTicketAndOverlongTitle() throws Exception {
        LocalValidatorFactoryBean validatorBean = new LocalValidatorFactoryBean();
        validatorBean.afterPropertiesSet();

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new TicketController(ticketService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validatorBean)
                .build();

        Authentication auth = new UsernamePasswordAuthenticationToken(
                employee.getId(), null, List.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));

        UUID missingId = UUID.randomUUID();
        when(ticketRepo.findById(missingId)).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/helpdesk/tickets/" + missingId).principal(auth))
                .andExpect(status().isNotFound());

        String overlongTitle = "X".repeat(260);
        String body = new ObjectMapper().writeValueAsString(Map.of(
                "categoryId", UUID.randomUUID().toString(),
                "title", overlongTitle,
                "description", "Too long title test"
        ));
        mockMvc.perform(post("/api/helpdesk/tickets")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());

        GlobalExceptionHandler geh = new GlobalExceptionHandler();
        var notFoundResp = geh.handleNotFound(new NoHandlerFoundException("GET", "/api/unknown-route", org.springframework.http.HttpHeaders.EMPTY));
        assertThat(notFoundResp.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("F12: /colleagues exposes only id, fullName, jobTitle and department")
    void f12_colleaguesEndpointMinimizesFields() throws Exception {
        UserService userService = new UserService(
                userRepo, mock(RoleRepository.class), mock(DepartmentRepository.class), hierarchyRepo,
                new BCryptPasswordEncoder(4), leaveBalanceService, mock(LoginRateLimiter.class), mock(RefreshTokenService.class)
        );
        when(userRepo.findAllByStatusWithRolesAndDepartment("ACTIVE")).thenReturn(List.of(employee));

        List<ColleagueSummaryResponse> summaries = userService.getColleagueSummaries();
        assertThat(summaries).hasSize(1);
        assertThat(summaries.get(0).getFullName()).isEqualTo("Jane Doe");

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new UserController(userService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(get("/api/identity/users/colleagues"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].fullName").value("Jane Doe"))
                .andExpect(jsonPath("$.data[0].jobTitle").value("Analyst"))
                .andExpect(jsonPath("$.data[0].department.name").value("Engineering"))
                .andExpect(jsonPath("$.data[0].department.code").value("ENG"))
                .andExpect(jsonPath("$.data[0].employeeCode").doesNotExist())
                .andExpect(jsonPath("$.data[0].status").doesNotExist())
                .andExpect(jsonPath("$.data[0].roles").doesNotExist())
                .andExpect(jsonPath("$.data[0].permissions").doesNotExist())
                .andExpect(jsonPath("$.data[0].email").doesNotExist());
    }

    @Test
    @DisplayName("U2: /api/notifications/my deduplicates event channels and enforces recipient ownership")
    void u2_notificationsAreScopedPerUserAndDeduplicated() throws Exception {
        NotificationRepository notificationRepo = mock(NotificationRepository.class);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new NotificationController(notificationRepo))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        UUID eventId = UUID.randomUUID();
        EventOutbox event = EventOutbox.builder()
                .id(eventId)
                .eventType("LEAVE_APPROVED")
                .sourceDomain("LEAVE")
                .payload("{}")
                .status(OutboxStatus.PUBLISHED)
                .build();

        UUID slackId = UUID.randomUUID();
        Notification slackCopy = Notification.builder()
                .id(slackId)
                .recipient(employee)
                .event(event)
                .channel(NotificationChannel.SLACK)
                .message("Leave approved for 2 days")
                .status(NotificationStatus.SENT)
                .createdAt(OffsetDateTime.now())
                .build();

        Notification emailCopy = Notification.builder()
                .id(UUID.randomUUID())
                .recipient(employee)
                .event(event)
                .channel(NotificationChannel.EMAIL)
                .message("Leave approved for 2 days")
                .status(NotificationStatus.SENT)
                .createdAt(OffsetDateTime.now())
                .build();

        when(notificationRepo.findRecentWithEventByRecipientId(eq(employee.getId()), any()))
                .thenReturn(List.of(slackCopy, emailCopy));

        Authentication ownerAuth = new UsernamePasswordAuthenticationToken(
                employee.getId(), null, List.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));
        Authentication intruderAuth = new UsernamePasswordAuthenticationToken(
                UUID.randomUUID(), null, List.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE")));

        mockMvc.perform(get("/api/notifications/my").principal(ownerAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].eventType").value("LEAVE_APPROVED"))
                .andExpect(jsonPath("$.data[0].read").value(false));

        when(notificationRepo.findById(slackId)).thenReturn(Optional.of(slackCopy));
        when(notificationRepo.findByEventId(eventId)).thenReturn(List.of(slackCopy, emailCopy));

        mockMvc.perform(post("/api/notifications/" + slackId + "/read").principal(intruderAuth))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/notifications/" + slackId + "/read").principal(ownerAuth))
                .andExpect(status().isOk());

        assertThat(slackCopy.getReadAt()).isNotNull();
        assertThat(emailCopy.getReadAt()).isNotNull();
    }

    @Test
    @DisplayName("Validation errors surface field-specific reason in message alongside data map")
    void validationErrorsIncludeSpecificFieldDetailsInMessage() throws Exception {
        com.leavemgt.identity.service.UserService userService = mock(com.leavemgt.identity.service.UserService.class);
        MockMvc userMvc = MockMvcBuilders
                .standaloneSetup(new com.leavemgt.identity.controller.UserController(userService))
                .setControllerAdvice(new com.leavemgt.common.exception.GlobalExceptionHandler())
                .build();

        String weakPasswordPayload = """
                {
                  "firstName": "Test",
                  "lastName": "User",
                  "email": "test.user@org.local",
                  "password": "password123",
                  "roleName": "EMPLOYEE"
                }
                """;

        userMvc.perform(post("/api/identity/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(weakPasswordPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Password must be 8-72 characters")))
                .andExpect(jsonPath("$.data.password").value(org.hamcrest.Matchers.containsString("Password must be 8-72 characters")));
    }
}
