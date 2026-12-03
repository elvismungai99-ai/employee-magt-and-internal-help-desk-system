package com.leavemgt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.leavemgt.auth.controller.AuthController;
import com.leavemgt.auth.dto.ForgotPasswordRequest;
import com.leavemgt.auth.dto.ResetPasswordTokenRequest;
import com.leavemgt.auth.service.AuthService;
import com.leavemgt.common.exception.GlobalExceptionHandler;
import com.leavemgt.common.security.JwtService;
import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.helpdesk.dto.AddCommentRequest;
import com.leavemgt.helpdesk.dto.AssignTicketRequest;
import com.leavemgt.helpdesk.dto.CreateTicketRequest;
import com.leavemgt.helpdesk.dto.ResolveTicketRequest;
import com.leavemgt.helpdesk.entity.*;
import com.leavemgt.helpdesk.repository.*;
import com.leavemgt.helpdesk.service.TicketService;
import com.leavemgt.identity.controller.DepartmentController;
import com.leavemgt.identity.dto.CreateUserRequest;
import com.leavemgt.identity.dto.DepartmentRequest;
import com.leavemgt.identity.dto.UpdateUserRequest;
import com.leavemgt.identity.entity.*;
import com.leavemgt.identity.repository.*;
import com.leavemgt.identity.service.UserService;
import com.leavemgt.leave.dto.AdjustBalanceRequest;
import com.leavemgt.leave.dto.ApprovalDecisionRequest;
import com.leavemgt.leave.dto.SubmitCompOffRequest;
import com.leavemgt.leave.dto.SubmitEncashmentRequest;
import com.leavemgt.leave.dto.SubmitLeaveRequest;
import com.leavemgt.leave.engine.AccrualRunResult;
import com.leavemgt.leave.engine.BalanceAccrualEngine;
import com.leavemgt.leave.entity.*;
import com.leavemgt.leave.repository.*;
import com.leavemgt.leave.service.*;
import com.leavemgt.notification.service.NotificationDispatcher;
import com.leavemgt.notification.service.NotificationSender;
import com.leavemgt.platform.entity.EventOutbox;
import com.leavemgt.platform.entity.Notification;
import com.leavemgt.platform.entity.NotificationStatus;
import com.leavemgt.platform.entity.OutboxStatus;
import com.leavemgt.platform.repository.NotificationRepository;
import com.leavemgt.platform.service.AuditLogService;
import com.leavemgt.platform.service.EventPublisherService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class Section4MissingFeaturesRegressionTest {

    private UserRepository userRepo;
    private RoleRepository roleRepo;
    private DepartmentRepository deptRepo;
    private ReportingHierarchyRepository hierarchyRepo;
    private RefreshTokenRepository refreshTokenRepo;
    private PasswordResetTokenRepository resetTokenRepo;
    private LeaveTypeRepository leaveTypeRepo;
    private LeavePolicyRepository policyRepo;
    private LeaveBalanceRepository balanceRepo;
    private BalanceTransactionRepository txRepo;
    private LeaveRequestRepository leaveRequestRepo;
    private LeaveApprovalRepository leaveApprovalRepo;
    private CompOffRequestRepository compOffRepo;
    private LeaveEncashmentRequestRepository encashRepo;
    private TicketRepository ticketRepo;
    private TicketCommentRepository commentRepo;
    private TicketAttachmentRepository attachmentRepo;
    private TicketRoutingHistoryRepository routingRepo;
    private TicketCategoryRepository categoryRepo;
    private SupportQueueRepository queueRepo;
    private QueueMemberRepository queueMemberRepo;
    private SlaPolicyRepository slaPolicyRepo;
    private NotificationRepository notificationRepo;
    private AuditLogService auditLogService;
    private EventPublisherService eventPublisherService;

    private User hrAdmin;
    private User femaleEmp;
    private User maleAgent;
    private Department itDept;
    private Role empRole;
    private Role hrRole;
    private Role agentRole;

    @BeforeEach
    void setUp() {
        userRepo = mock(UserRepository.class);
        roleRepo = mock(RoleRepository.class);
        deptRepo = mock(DepartmentRepository.class);
        hierarchyRepo = mock(ReportingHierarchyRepository.class);
        refreshTokenRepo = mock(RefreshTokenRepository.class);
        resetTokenRepo = mock(PasswordResetTokenRepository.class);
        leaveTypeRepo = mock(LeaveTypeRepository.class);
        policyRepo = mock(LeavePolicyRepository.class);
        balanceRepo = mock(LeaveBalanceRepository.class);
        txRepo = mock(BalanceTransactionRepository.class);
        leaveRequestRepo = mock(LeaveRequestRepository.class);
        leaveApprovalRepo = mock(LeaveApprovalRepository.class);
        compOffRepo = mock(CompOffRequestRepository.class);
        encashRepo = mock(LeaveEncashmentRequestRepository.class);
        ticketRepo = mock(TicketRepository.class);
        commentRepo = mock(TicketCommentRepository.class);
        attachmentRepo = mock(TicketAttachmentRepository.class);
        routingRepo = mock(TicketRoutingHistoryRepository.class);
        categoryRepo = mock(TicketCategoryRepository.class);
        queueRepo = mock(SupportQueueRepository.class);
        queueMemberRepo = mock(QueueMemberRepository.class);
        slaPolicyRepo = mock(SlaPolicyRepository.class);
        notificationRepo = mock(NotificationRepository.class);
        auditLogService = mock(AuditLogService.class);
        eventPublisherService = mock(EventPublisherService.class);

        itDept = Department.builder().id(UUID.randomUUID()).name("Information Technology").code("IT").build();
        empRole = Role.builder().id(UUID.randomUUID()).name("EMPLOYEE").permissions(Set.of()).build();
        hrRole = Role.builder().id(UUID.randomUUID()).name("HR_ADMIN").permissions(Set.of()).build();
        agentRole = Role.builder().id(UUID.randomUUID()).name("SUPPORT_AGENT").permissions(Set.of()).build();

        hrAdmin = User.builder()
                .id(UUID.randomUUID()).email("hr@org.local").firstName("HR").lastName("Admin")
                .employeeCode("HR-001").passwordHash("hash").status("ACTIVE").tokenVersion(0)
                .department(itDept).roles(new HashSet<>(Set.of(hrRole))).build();
        femaleEmp = User.builder()
                .id(UUID.randomUUID()).email("sarah@org.local").firstName("Sarah").lastName("Employee")
                .employeeCode("EMP-101").passwordHash("hash").gender("FEMALE").status("ACTIVE").tokenVersion(0)
                .department(itDept).roles(new HashSet<>(Set.of(empRole))).build();
        maleAgent = User.builder()
                .id(UUID.randomUUID()).email("david@org.local").firstName("David").lastName("Agent")
                .employeeCode("AGT-102").passwordHash("hash").gender("MALE").status("ACTIVE").tokenVersion(0)
                .department(itDept).roles(new HashSet<>(Set.of(agentRole))).build();
    }

    @Test
    @DisplayName("Section 4: Forgot & Reset Password token issues hashed link, resets password, increments tokenVersion, and enforces single use")
    void forgotAndResetPasswordFlowWorksSecurely() throws Exception {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
        RefreshTokenService refreshTokenService = new RefreshTokenService(refreshTokenRepo);
        LoginRateLimiter rateLimiter = new LoginRateLimiter();
        JwtService jwtService = new JwtService(new MockEnvironment());
        ReflectionTestUtils.setField(jwtService, "secret", "");
        jwtService.validateJwtConfiguration();

        JavaMailSender mailSender = mock(JavaMailSender.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> mailProvider = mock(ObjectProvider.class);
        when(mailProvider.getIfAvailable()).thenReturn(mailSender);
        NotificationSender notificationSender = new NotificationSender(mailProvider, new ObjectMapper());

        AuthService authService = new AuthService(
                userRepo, roleRepo, deptRepo, encoder, jwtService, refreshTokenService, rateLimiter, mock(LeaveBalanceService.class)
        );
        ReflectionTestUtils.setField(authService, "passwordResetTokenRepository", resetTokenRepo);
        ReflectionTestUtils.setField(authService, "notificationSender", notificationSender);
        ReflectionTestUtils.setField(authService, "auditLogService", auditLogService);
        ReflectionTestUtils.setField(authService, "frontendBaseUrl", "https://portal.example.org");

        when(userRepo.findAllByEmailIgnoreCase("sarah@org.local")).thenReturn(List.of(femaleEmp));
        when(userRepo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(resetTokenRepo.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(new ForgotPasswordRequest("sarah@org.local"))))
                .andExpect(status().isOk());

        ArgumentCaptor<SimpleMailMessage> mailCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mailCaptor.capture());
        String emailBody = mailCaptor.getValue().getText();
        assertThat(emailBody).contains("https://portal.example.org/forgot-password?token=");
        String rawToken = emailBody.substring(emailBody.indexOf("token=") + 6, emailBody.indexOf("\n\nIf you did not")).trim();

        ArgumentCaptor<PasswordResetToken> tokenCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(resetTokenRepo).save(tokenCaptor.capture());
        PasswordResetToken savedResetToken = tokenCaptor.getValue();
        assertThat(savedResetToken.getTokenHash()).isEqualTo(refreshTokenService.hashToken(rawToken));

        when(resetTokenRepo.findByTokenHashWithUser(savedResetToken.getTokenHash())).thenReturn(Optional.of(savedResetToken));

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(new ResetPasswordTokenRequest(rawToken, "StrongNewPass1!"))))
                .andExpect(status().isOk());

        assertThat(encoder.matches("StrongNewPass1!", femaleEmp.getPasswordHash())).isTrue();
        assertThat(femaleEmp.getTokenVersion()).isEqualTo(1);
        assertThat(savedResetToken.isUsed()).isTrue();
        verify(refreshTokenRepo).revokeAllActiveByUserId(eq(femaleEmp.getId()), any());
        verify(auditLogService).log(eq(femaleEmp.getId()), eq("sarah@org.local"), eq("PASSWORD_RESET_COMPLETED"), eq("USER"), eq(femaleEmp.getId().toString()), any(), any());

        // Single-use guarantee
        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(new ResetPasswordTokenRequest(rawToken, "AnotherPass9!"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Section 4: Deactivating leaver revokes sessions, unassigns open tickets, clears hierarchy, and editing user role revokes tokens")
    void deactivateLeaverEditUserAndManageDepartments() throws Exception {
        RefreshTokenService refreshTokenService = new RefreshTokenService(refreshTokenRepo);
        LoginRateLimiter rateLimiter = new LoginRateLimiter();
        LeaveBalanceService leaveBalanceService = mock(LeaveBalanceService.class);

        UserService userService = new UserService(
                userRepo, roleRepo, deptRepo, hierarchyRepo, new BCryptPasswordEncoder(4),
                leaveBalanceService, rateLimiter, refreshTokenService
        );
        ReflectionTestUtils.setField(userService, "auditLogService", auditLogService);
        ReflectionTestUtils.setField(userService, "ticketRepository", ticketRepo);
        ReflectionTestUtils.setField(userService, "ticketRoutingHistoryRepository", routingRepo);
        ReflectionTestUtils.setField(userService, "queueMemberRepository", queueMemberRepo);

        // 1. Update user role & department
        when(userRepo.findById(femaleEmp.getId())).thenReturn(Optional.of(femaleEmp));
        when(userRepo.findById(hrAdmin.getId())).thenReturn(Optional.of(hrAdmin));
        when(roleRepo.findByName("LINE_MANAGER")).thenReturn(Optional.of(Role.builder().id(UUID.randomUUID()).name("LINE_MANAGER").permissions(Set.of()).build()));
        when(deptRepo.findById(itDept.getId())).thenReturn(Optional.of(itDept));
        when(userRepo.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(UUID.randomUUID());
            return u;
        });
        when(hierarchyRepo.findCurrentManagerForEmployee(any())).thenReturn(Optional.empty());

        var updatedProfile = userService.updateUser(femaleEmp.getId(), UpdateUserRequest.builder()
                .roleName("LINE_MANAGER")
                .departmentId(itDept.getId())
                .jobTitle("Team Lead")
                .build(), hrAdmin.getId());

        assertThat(updatedProfile.getRoles()).containsExactly("LINE_MANAGER");
        assertThat(femaleEmp.getTokenVersion()).isEqualTo(1);
        verify(refreshTokenRepo).revokeAllActiveByUserId(eq(femaleEmp.getId()), any());
        verify(auditLogService).log(eq(hrAdmin.getId()), eq("hr@org.local"), eq("USER_ROLE_CHANGED"), eq("USER"), eq(femaleEmp.getId().toString()), any(), any());

        // 2. Deactivate leaver (agent with open ticket & hierarchy)
        Ticket openTicket = Ticket.builder()
                .id(UUID.randomUUID()).ticketNumber("TICK-777").title("VPN issue").description("Cannot connect")
                .requester(femaleEmp).assignedAgent(maleAgent).status(TicketStatus.IN_PROGRESS).priority(TicketPriority.MEDIUM).build();
        QueueMember qm = QueueMember.builder().agentUser(maleAgent).isActive(true).build();
        ReportingHierarchy empRh = ReportingHierarchy.builder().id(UUID.randomUUID()).employee(maleAgent).manager(hrAdmin).isActive(true).build();

        when(userRepo.findById(maleAgent.getId())).thenReturn(Optional.of(maleAgent));
        when(hierarchyRepo.findActiveHierarchyForEmployee(eq(maleAgent.getId()), any())).thenReturn(List.of(empRh));
        when(hierarchyRepo.findActiveSubordinatesForManager(eq(maleAgent.getId()), any())).thenReturn(List.of());
        when(queueMemberRepo.findByAgentUserIdAndIsActiveTrue(maleAgent.getId())).thenReturn(List.of(qm));
        when(ticketRepo.findOpenTicketsByAssignedAgentId(eq(maleAgent.getId()), any())).thenReturn(List.of(openTicket));

        var deactivated = userService.deactivateUser(maleAgent.getId(), hrAdmin.getId());
        assertThat(deactivated.getStatus()).isEqualTo("INACTIVE");
        assertThat(maleAgent.getTokenVersion()).isEqualTo(1);
        assertThat(openTicket.getAssignedAgent()).isNull();
        assertThat(openTicket.getStatus()).isEqualTo(TicketStatus.TRIAGED);
        assertThat(qm.getIsActive()).isFalse();
        assertThat(empRh.getIsActive()).isFalse();
        verify(routingRepo).save(any(TicketRoutingHistory.class));
        verify(auditLogService).log(eq(hrAdmin.getId()), eq("hr@org.local"), eq("USER_DEACTIVATED"), eq("USER"), eq(maleAgent.getId().toString()), any(), any());

        // Prevent self-deactivation
        assertThatThrownBy(() -> userService.deactivateUser(hrAdmin.getId(), hrAdmin.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot deactivate their own account");

        // 3. Create user audit log
        when(userRepo.existsByEmailIgnoreCase("new@org.local")).thenReturn(false);
        when(roleRepo.findByName("EMPLOYEE")).thenReturn(Optional.of(empRole));
        when(userRepo.existsByEmployeeCode(any())).thenReturn(false);
        userService.createUserByAdmin(CreateUserRequest.builder()
                .firstName("New").lastName("Hire").email("new@org.local").password("StrongPass1!")
                .roleName("EMPLOYEE").gender("FEMALE").build());
        verify(auditLogService).log(any(), eq("HR_ADMIN"), eq("USER_CREATED"), eq("USER"), any(), any(), any());

        // 4. Department management endpoints
        DepartmentController deptController = new DepartmentController(deptRepo);
        ReflectionTestUtils.setField(deptController, "auditLogService", auditLogService);
        MockMvc deptMvc = MockMvcBuilders.standaloneSetup(deptController).setControllerAdvice(new GlobalExceptionHandler()).build();
        when(deptRepo.findByName("Finance")).thenReturn(Optional.empty());
        when(deptRepo.findByCode("FIN")).thenReturn(Optional.empty());
        when(deptRepo.save(any(Department.class))).thenAnswer(inv -> {
            Department d = inv.getArgument(0);
            if (d.getId() == null) d.setId(UUID.randomUUID());
            return d;
        });

        deptMvc.perform(post("/api/identity/departments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(new DepartmentRequest("Finance", "FIN", null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("FIN"));

        when(deptRepo.findById(itDept.getId())).thenReturn(Optional.of(itDept));
        when(deptRepo.findByName("Information Tech")).thenReturn(Optional.empty());
        when(deptRepo.findByCode("IT")).thenReturn(Optional.of(itDept));
        deptMvc.perform(put("/api/identity/departments/" + itDept.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(new DepartmentRequest("Information Tech", "IT", null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Information Tech"));
    }

    @Test
    @DisplayName("Section 4: Maternity & Paternity gender eligibility and conflicting parental leave restrictions are enforced")
    void maternityAndPaternityEligibilityRulesEnforced() {
        LeaveBalanceService balanceService = mock(LeaveBalanceService.class);
        LeaveRequestService leaveService = new LeaveRequestService(
                leaveRequestRepo, leaveApprovalRepo, balanceRepo, leaveTypeRepo, txRepo, hierarchyRepo,
                userRepo, eventPublisherService, new HolidayService(), balanceService
        );

        LeaveType maternity = LeaveType.builder()
                .id(UUID.randomUUID()).code("MATERNITY").name("Maternity Leave").eligibleGender("FEMALE").requiresAttachment(false).isActive(true).build();
        LeaveType paternity = LeaveType.builder()
                .id(UUID.randomUUID()).code("PATERNITY").name("Paternity Leave").eligibleGender("MALE").requiresAttachment(false).isActive(true).build();

        LocalDate nextMon = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));

        // Male applying for Maternity -> rejected
        when(userRepo.findByIdWithLock(maleAgent.getId())).thenReturn(Optional.of(maleAgent));
        when(leaveTypeRepo.findById(maternity.getId())).thenReturn(Optional.of(maternity));

        SubmitLeaveRequest maleMaternityReq = new SubmitLeaveRequest();
        maleMaternityReq.setLeaveTypeId(maternity.getId());
        maleMaternityReq.setStartDate(nextMon);
        maleMaternityReq.setEndDate(nextMon.plusDays(4));
        maleMaternityReq.setReason("Parental leave");

        assertThatThrownBy(() -> leaveService.submitRequest(maleMaternityReq, maleAgent.getId(), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("restricted to female employees");

        // Female applying for Paternity -> rejected
        when(userRepo.findByIdWithLock(femaleEmp.getId())).thenReturn(Optional.of(femaleEmp));
        when(leaveTypeRepo.findById(paternity.getId())).thenReturn(Optional.of(paternity));

        SubmitLeaveRequest femalePaternityReq = new SubmitLeaveRequest();
        femalePaternityReq.setLeaveTypeId(paternity.getId());
        femalePaternityReq.setStartDate(nextMon);
        femalePaternityReq.setEndDate(nextMon.plusDays(4));
        femalePaternityReq.setReason("Parental leave");

        assertThatThrownBy(() -> leaveService.submitRequest(femalePaternityReq, femaleEmp.getId(), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("restricted to male employees");

        // Unspecified gender -> rejected with profile update prompt
        User unspecifiedUser = User.builder().id(UUID.randomUUID()).email("u@org.local").status("ACTIVE").gender(null).roles(Set.of(empRole)).build();
        when(userRepo.findByIdWithLock(unspecifiedUser.getId())).thenReturn(Optional.of(unspecifiedUser));
        assertThatThrownBy(() -> leaveService.submitRequest(femalePaternityReq, unspecifiedUser.getId(), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gender eligibility is not set");
    }

    @Test
    @DisplayName("Section 4: Unconfigured SMTP marks notifications SKIPPED (not SENT), new events trigger notifications & audit logs, and year-end carryover caps unused days")
    void notificationsStatusEventsAuditAndYearEndCarryover() throws Exception {
        // 1. SMTP unconfigured -> SKIPPED; configured -> SENT
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> emptyMailProvider = mock(ObjectProvider.class);
        when(emptyMailProvider.getIfAvailable()).thenReturn(null);
        NotificationSender unconfiguredSender = new NotificationSender(emptyMailProvider, new ObjectMapper());

        NotificationDispatcher dispatcher = new NotificationDispatcher(
                notificationRepo, userRepo, queueMemberRepo, unconfiguredSender, new ObjectMapper()
        );

        when(notificationRepo.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            if (n.getId() == null) n.setId(UUID.randomUUID());
            return n;
        });
        when(userRepo.findById(femaleEmp.getId())).thenReturn(Optional.of(femaleEmp));

        EventOutbox rejectedLeaveEvent = EventOutbox.builder()
                .id(UUID.randomUUID()).eventType("LeaveRejected").sourceDomain("LEAVE").status(OutboxStatus.PUBLISHED)
                .payload("{\"employeeId\":\"" + femaleEmp.getId() + "\",\"startDate\":\"2027-01-10\",\"endDate\":\"2027-01-12\",\"reason\":\"Peak period\"}")
                .build();
        dispatcher.handle(rejectedLeaveEvent);

        ArgumentCaptor<Notification> notifCaptor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepo, atLeastOnce()).save(notifCaptor.capture());
        Notification savedSkipped = notifCaptor.getValue();
        assertThat(savedSkipped.getStatus()).isEqualTo(NotificationStatus.SKIPPED);
        assertThat(savedSkipped.getSentAt()).isNull();
        assertThat(savedSkipped.getMessage()).contains("rejected").contains("Peak period");

        // Configured JavaMailSender -> SENT
        JavaMailSender activeMailSender = mock(JavaMailSender.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> activeMailProvider = mock(ObjectProvider.class);
        when(activeMailProvider.getIfAvailable()).thenReturn(activeMailSender);
        NotificationSender activeSender = new NotificationSender(activeMailProvider, new ObjectMapper());
        NotificationDispatcher activeDispatcher = new NotificationDispatcher(
                notificationRepo, userRepo, queueMemberRepo, activeSender, new ObjectMapper()
        );
        NotificationRepository activeNotifRepo = mock(NotificationRepository.class);
        when(activeNotifRepo.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            if (n.getId() == null) n.setId(UUID.randomUUID());
            return n;
        });
        activeDispatcher = new NotificationDispatcher(activeNotifRepo, userRepo, queueMemberRepo, activeSender, new ObjectMapper());

        EventOutbox resolvedTicketEvent = EventOutbox.builder()
                .id(UUID.randomUUID()).eventType("TicketResolved").sourceDomain("HELPDESK").status(OutboxStatus.PUBLISHED)
                .payload("{\"ticketNumber\":\"TICK-505\",\"title\":\"Laptop fix\",\"requesterId\":\"" + femaleEmp.getId() + "\"}")
                .build();
        activeDispatcher.handle(resolvedTicketEvent);

        ArgumentCaptor<Notification> sentCaptor = ArgumentCaptor.forClass(Notification.class);
        verify(activeNotifRepo, atLeastOnce()).save(sentCaptor.capture());
        Notification savedSent = sentCaptor.getValue();
        assertThat(savedSent.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(savedSent.getSentAt()).isNotNull();

        // 2. Ticket events & audit logs
        TicketService ticketService = new TicketService(
                ticketRepo, commentRepo, attachmentRepo, routingRepo, categoryRepo, queueRepo, queueMemberRepo, slaPolicyRepo, userRepo, leaveRequestRepo
        );
        ReflectionTestUtils.setField(ticketService, "auditLogService", auditLogService);
        ReflectionTestUtils.setField(ticketService, "eventPublisherService", eventPublisherService);

        TicketCategory cat = TicketCategory.builder().id(UUID.randomUUID()).name("IT Support").code("IT").defaultPriority(TicketPriority.MEDIUM).isActive(true).build();
        SupportQueue queue = SupportQueue.builder().id(UUID.randomUUID()).name("Tier 1 Support").isActive(true).build();
        when(userRepo.findById(femaleEmp.getId())).thenReturn(Optional.of(femaleEmp));
        when(userRepo.findById(maleAgent.getId())).thenReturn(Optional.of(maleAgent));
        when(categoryRepo.findById(cat.getId())).thenReturn(Optional.of(cat));
        when(queueRepo.findByName("Tier 1 Support")).thenReturn(Optional.of(queue));
        when(ticketRepo.generateNextTicketNumber()).thenReturn("TICK-901");
        when(ticketRepo.save(any(Ticket.class))).thenAnswer(inv -> {
            Ticket t = inv.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID());
            return t;
        });

        CreateTicketRequest createReq = new CreateTicketRequest();
        createReq.setCategoryId(cat.getId());
        createReq.setTitle("Printer offline");
        createReq.setDescription("Cannot print on Floor 2");
        var createdTicket = ticketService.createTicket(createReq, femaleEmp.getId());
        verify(eventPublisherService).publishEvent(eq("TicketCreated"), eq("HELPDESK"), any());
        verify(auditLogService).log(eq(femaleEmp.getId()), eq("sarah@org.local"), eq("TICKET_CREATED"), eq("TICKET"), any(), any(), any());

        Ticket persistedTicket = Ticket.builder()
                .id(createdTicket.getId()).ticketNumber("TICK-901").title("Printer offline")
                .requester(femaleEmp).queue(queue).status(TicketStatus.NEW).priority(TicketPriority.MEDIUM).build();
        when(ticketRepo.findById(persistedTicket.getId())).thenReturn(Optional.of(persistedTicket));
        when(queueMemberRepo.isAgentActiveInQueue(queue.getId(), maleAgent.getId())).thenReturn(true);

        AssignTicketRequest assignReq = new AssignTicketRequest();
        assignReq.setAgentUserId(maleAgent.getId());
        ticketService.assignTicket(persistedTicket.getId(), assignReq, maleAgent.getId(), false);
        verify(eventPublisherService).publishEvent(eq("TicketAssigned"), eq("HELPDESK"), any());
        verify(auditLogService).log(eq(maleAgent.getId()), any(), eq("TICKET_ASSIGNED"), eq("TICKET"), any(), any(), any());

        AddCommentRequest commentReq = new AddCommentRequest();
        commentReq.setContent("Checking printer spooler");
        commentReq.setIsInternal(false);
        when(commentRepo.save(any(TicketComment.class))).thenAnswer(inv -> {
            TicketComment c = inv.getArgument(0);
            if (c.getId() == null) c.setId(UUID.randomUUID());
            return c;
        });
        ticketService.addComment(persistedTicket.getId(), commentReq, maleAgent.getId(), false, true);
        verify(eventPublisherService).publishEvent(eq("TicketCommented"), eq("HELPDESK"), any());
        verify(auditLogService).log(eq(maleAgent.getId()), eq("david@org.local"), eq("TICKET_COMMENTED"), eq("TICKET"), any(), any(), any());

        ResolveTicketRequest resolveReq = new ResolveTicketRequest();
        resolveReq.setResolutionNotes("Spooler restarted");
        ticketService.resolveTicket(persistedTicket.getId(), resolveReq, maleAgent.getId(), false);
        verify(eventPublisherService).publishEvent(eq("TicketResolved"), eq("HELPDESK"), any());
        verify(auditLogService).log(eq(maleAgent.getId()), any(), eq("TICKET_RESOLVED"), eq("TICKET"), any(), any(), any());

        // 3. Audit log checks for Comp-Off & Balance Adjustment
        when(userRepo.findById(hrAdmin.getId())).thenReturn(Optional.of(hrAdmin));
        LeaveBalanceService balanceService = new LeaveBalanceService(balanceRepo, leaveTypeRepo, policyRepo, txRepo, userRepo);
        ReflectionTestUtils.setField(balanceService, "auditLogService", auditLogService);
        LeaveType annual = LeaveType.builder().id(UUID.randomUUID()).code("ANNUAL").name("Annual Leave").isActive(true).isEncashable(true).build();
        LeaveBalance bal = LeaveBalance.builder()
                .id(UUID.randomUUID()).user(femaleEmp).leaveType(annual).year(2026)
                .entitledDays(new BigDecimal("21.00")).accruedDays(new BigDecimal("21.00"))
                .usedDays(new BigDecimal("6.00")).pendingDays(new BigDecimal("2.00"))
                .carriedOverDays(BigDecimal.ZERO).compOffDays(BigDecimal.ZERO).build();
        when(balanceRepo.findById(bal.getId())).thenReturn(Optional.of(bal));
        when(balanceRepo.save(any(LeaveBalance.class))).thenAnswer(inv -> inv.getArgument(0));
        when(txRepo.save(any(BalanceTransaction.class))).thenAnswer(inv -> inv.getArgument(0));

        AdjustBalanceRequest adjReq = new AdjustBalanceRequest();
        adjReq.setTransactionType(TransactionType.MANUAL_ADJUSTMENT);
        adjReq.setAmountDays(new BigDecimal("2.00"));
        adjReq.setDescription("Recognition bonus");
        balanceService.adjustBalance(bal.getId(), adjReq, hrAdmin.getId());
        verify(auditLogService).log(eq(hrAdmin.getId()), eq("hr@org.local"), eq("BALANCE_ADJUSTED"), eq("LEAVE_BALANCE"), eq(bal.getId().toString()), any(), any());

        // 4. Year-end carryover caps unused (accrued - used - pending = 23 - 6 - 2 = 15) to maxCarryoverDays (7.00)
        LeavePolicy annualPolicy = LeavePolicy.builder()
                .id(UUID.randomUUID()).leaveType(annual).policyName("Standard Annual").effectiveYear(2026)
                .annualAllowance(new BigDecimal("21.00")).maxCarryoverDays(new BigDecimal("7.00")).isActive(true).build();
        when(policyRepo.findAll()).thenReturn(List.of(annualPolicy));
        when(userRepo.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(femaleEmp)));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYear(femaleEmp.getId(), annual.getId(), 2026)).thenReturn(Optional.of(bal));
        when(balanceRepo.findByUserIdAndLeaveTypeIdAndYear(femaleEmp.getId(), annual.getId(), 2027)).thenReturn(Optional.empty());

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        BalanceAccrualEngine engine = new BalanceAccrualEngine(policyRepo, balanceRepo, txRepo, userRepo, txManager);

        AccrualRunResult carryoverResult = engine.runYearEndCarryover(2026, 2027, "TEST");
        assertThat(carryoverResult.getStatus()).isEqualTo("SUCCESS");
        assertThat(carryoverResult.getBalancesAccrued()).isEqualTo(1);
        verify(balanceRepo).save(argThat(nextBal ->
                nextBal.getYear() == 2027
                        && nextBal.getCarriedOverDays().compareTo(new BigDecimal("7.00")) == 0));
        verify(txRepo).save(argThat(tx ->
                tx.getTransactionType() == TransactionType.CARRYOVER_RESET
                        && tx.getAmountDays().compareTo(new BigDecimal("7.00")) == 0));
    }
}
