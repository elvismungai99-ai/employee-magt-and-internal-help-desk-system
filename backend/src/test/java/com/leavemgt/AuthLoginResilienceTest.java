package com.leavemgt;

import com.leavemgt.auth.controller.AuthController;
import com.leavemgt.auth.dto.AuthResponse;
import com.leavemgt.auth.dto.LoginRequest;
import com.leavemgt.auth.service.AuthService;
import com.leavemgt.common.exception.GlobalExceptionHandler;
import com.leavemgt.common.security.JwtService;
import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.identity.dto.UserProfileResponse;
import com.leavemgt.identity.entity.RefreshToken;
import com.leavemgt.identity.entity.Role;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.DepartmentRepository;
import com.leavemgt.identity.repository.ReportingHierarchyRepository;
import com.leavemgt.identity.repository.RoleRepository;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.identity.service.UserService;
import com.leavemgt.leave.service.LeaveBalanceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pure unit & standalone MockMvc regression tests verifying that login, profile loading,
 * JWT configuration, and global exception handling never crash with unexpected HTTP 500 errors.
 */
@ExtendWith(MockitoExtension.class)
public class AuthLoginResilienceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private DepartmentRepository departmentRepository;
    @Mock
    private ReportingHierarchyRepository hierarchyRepository;
    @Mock
    private RefreshTokenService refreshTokenService;
    @Mock
    private LeaveBalanceService leaveBalanceService;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private LoginRateLimiter loginRateLimiter;
    private AuthService authService;
    private UserService userService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        MockEnvironment devEnv = new MockEnvironment();
        jwtService = new JwtService(devEnv);
        ReflectionTestUtils.setField(jwtService, "secret", "");
        ReflectionTestUtils.setField(jwtService, "accessTokenExpirationMs", 3600000L);
        jwtService.validateJwtConfiguration();

        loginRateLimiter = new LoginRateLimiter();
        ReflectionTestUtils.setField(loginRateLimiter, "maxFailedAttempts", 5);
        ReflectionTestUtils.setField(loginRateLimiter, "lockoutDurationMinutes", 15);
        ReflectionTestUtils.setField(loginRateLimiter, "maxEntries", 1000);

        authService = new AuthService(
                userRepository,
                roleRepository,
                departmentRepository,
                passwordEncoder,
                jwtService,
                refreshTokenService,
                loginRateLimiter,
                leaveBalanceService
        );
        ReflectionTestUtils.setField(authService, "accessTokenExpirationMs", 3600000L);

        userService = new UserService(
                userRepository,
                roleRepository,
                departmentRepository,
                hierarchyRepository,
                passwordEncoder,
                leaveBalanceService,
                loginRateLimiter,
                refreshTokenService
        );

        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("Login handles legacy duplicate mixed-case email rows without throwing 500")
    void loginResolvesDuplicateLegacyEmailRowsSafely() {
        String rawPass = "StrongPass123!";
        String hash = passwordEncoder.encode(rawPass);

        User inactiveLegacy = User.builder()
                .id(UUID.randomUUID())
                .email("Alice.Dev@Org.Local")
                .passwordHash(hash)
                .firstName("Alice")
                .lastName("Old")
                .status("INACTIVE")
                .roles(new HashSet<>())
                .build();

        Role empRole = Role.builder().id(UUID.randomUUID()).name("EMPLOYEE").permissions(null).build();
        User activeCanonical = User.builder()
                .id(UUID.randomUUID())
                .email("alice.dev@org.local")
                .passwordHash(hash)
                .firstName("Alice")
                .lastName("Dev")
                .status("ACTIVE")
                .roles(Set.of(empRole))
                .build();

        when(userRepository.findAllByEmailIgnoreCase("alice.dev@org.local"))
                .thenReturn(List.of(inactiveLegacy, activeCanonical));
        when(refreshTokenService.createRefreshToken(activeCanonical))
                .thenReturn(new RefreshTokenService.TokenPair("opaque-refresh-token", new RefreshToken()));

        AuthResponse response = authService.login(
                LoginRequest.builder().email("ALICE.DEV@ORG.LOCAL").password(rawPass).build(),
                "127.0.0.1"
        );

        assertThat(response.getUserId()).isEqualTo(activeCanonical.getId());
        assertThat(response.getAccessToken()).isNotBlank();
        assertThat(jwtService.isTokenValid(response.getAccessToken())).isTrue();
    }

    @Test
    @DisplayName("Login handles corrupted or null password hashes as 401 BadCredentials instead of 500")
    void loginHandlesCorruptedPasswordHashWithout500() {
        User corruptedUser = User.builder()
                .id(UUID.randomUUID())
                .email("legacy@org.local")
                .passwordHash("plaintext-not-bcrypt")
                .firstName("Legacy")
                .lastName("User")
                .status("ACTIVE")
                .roles(null)
                .build();

        when(userRepository.findAllByEmailIgnoreCase("legacy@org.local"))
                .thenReturn(List.of(corruptedUser));

        assertThatThrownBy(() -> authService.login(
                LoginRequest.builder().email("legacy@org.local").password("anything").build(),
                "127.0.0.1"
        )).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("Profile load (/me) degrades gracefully if reporting hierarchy lookup fails, preventing login 500")
    void profileLoadDegradesGracefullyWhenHierarchyThrows() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .employeeCode("EMP-12345")
                .email("staff@org.local")
                .firstName("Staff")
                .lastName("Member")
                .status("ACTIVE")
                .roles(null)
                .build();

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(hierarchyRepository.findCurrentManagerForEmployee(userId))
                .thenThrow(new IllegalArgumentException("Legacy hierarchy mismatch"));

        UserProfileResponse profile = userService.getCurrentUserProfile(userId);

        assertThat(profile.getId()).isEqualTo(userId);
        assertThat(profile.getManager()).isNull();
        assertThat(profile.getRoles()).isEmpty();
    }

    @Test
    @DisplayName("GlobalExceptionHandler returns 503 on database outage and 400 on malformed JSON instead of 500")
    void globalExceptionHandlerPreventsFalse500Responses() throws Exception {
        // 1. Malformed JSON -> 400 Bad Request
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // 2. Database outage -> 503 Service Unavailable (not 500)
        doThrow(new DataAccessResourceFailureException("Connection refused"))
                .when(userRepository).findAllByEmailIgnoreCase(any());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"user@org.local\",\"password\":\"Pass1234!\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false));

        // 3. Constraint conflict -> 409 Conflict (not 500)
        doThrow(new DataIntegrityViolationException("duplicate key"))
                .when(userRepository).findAllByEmailIgnoreCase(any());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"user@org.local\",\"password\":\"Pass1234!\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("JwtService fails fast in production when JWT_SECRET is missing")
    void jwtServiceFailsFastInProductionWithoutSecret() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        JwtService prodJwt = new JwtService(prodEnv);
        ReflectionTestUtils.setField(prodJwt, "secret", "");

        assertThatThrownBy(prodJwt::validateJwtConfiguration)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    @DisplayName("First registered user is automatically promoted to ACTIVE HR_ADMIN and bootstrap-status reflects setup state")
    void firstRegisteredUserBecomesActiveHrAdmin() throws Exception {
        Role hrAdminRole = Role.builder().id(UUID.randomUUID()).name("HR_ADMIN").isSystemRole(true).build();
        when(userRepository.count()).thenReturn(0L);
        when(userRepository.existsByEmailIgnoreCase("founder@org.local")).thenReturn(false);
        when(userRepository.existsByEmployeeCode(any())).thenReturn(false);
        when(roleRepository.findByName("HR_ADMIN")).thenReturn(Optional.of(hrAdminRole));
        when(departmentRepository.findByCode("HR")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) {
                u.setId(UUID.randomUUID());
            }
            return u;
        });

        mockMvc.perform(get("/api/auth/bootstrap-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requiresInitialAdmin").value(true));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Elvis\",\"lastName\":\"Admin\",\"email\":\"founder@org.local\",\"password\":\"StrongPass123!\",\"role\":\"EMPLOYEE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.assignedRole").value("HR_ADMIN"));

        when(userRepository.count()).thenReturn(1L);
        mockMvc.perform(get("/api/auth/bootstrap-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requiresInitialAdmin").value(false));
    }

    @Test
    @DisplayName("Subsequent registrations cannot self-assign HR_ADMIN and require HR approval")
    void subsequentUserCannotSelfRegisterAsHrAdmin() throws Exception {
        ReflectionTestUtils.setField(authService, "requireRegistrationApproval", true);
        Role employeeRole = Role.builder().id(UUID.randomUUID()).name("EMPLOYEE").isSystemRole(true).build();
        when(userRepository.count()).thenReturn(1L);
        when(userRepository.existsByEmailIgnoreCase("second@org.local")).thenReturn(false);
        when(userRepository.existsByEmployeeCode(any())).thenReturn(false);
        when(roleRepository.findByName("EMPLOYEE")).thenReturn(Optional.of(employeeRole));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) {
                u.setId(UUID.randomUUID());
            }
            return u;
        });

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Second\",\"lastName\":\"User\",\"email\":\"second@org.local\",\"password\":\"StrongPass123!\",\"role\":\"HR_ADMIN\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.data.assignedRole").value("EMPLOYEE"));
    }

    @Test
    @DisplayName("FileUploadSecurityValidator accepts valid PDF magic bytes and rejects disguised HTML payloads")
    void fileUploadValidatorRejectsDisguisedHtmlAsPdf() throws Exception {
        var validPdf = new org.springframework.mock.web.MockMultipartFile(
                "file", "report.pdf", "application/pdf", "%PDF-1.7\n1 0 obj\n".getBytes()
        );
        com.leavemgt.common.security.FileUploadSecurityValidator.validateMagicBytes(validPdf, "pdf");

        var fakePdf = new org.springframework.mock.web.MockMultipartFile(
                "file", "evil.pdf", "application/pdf", "<html><script>alert(1)</script></html>".getBytes()
        );
        assertThatThrownBy(() -> com.leavemgt.common.security.FileUploadSecurityValidator.validateMagicBytes(fakePdf, "pdf"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(com.leavemgt.common.security.FileUploadSecurityValidator.resolveSafeMimeType("doc.pdf"))
                .isEqualTo("application/pdf");
        assertThat(com.leavemgt.common.security.FileUploadSecurityValidator.resolveSafeMimeType("unknown.xyz"))
                .isEqualTo("application/octet-stream");
    }
}
