package com.leavemgt.auth.controller;

import com.leavemgt.auth.dto.AuthResponse;
import com.leavemgt.auth.dto.ChangePasswordRequest;
import com.leavemgt.auth.dto.ForgotPasswordRequest;
import com.leavemgt.auth.dto.LoginRequest;
import com.leavemgt.auth.dto.RefreshTokenRequest;
import com.leavemgt.auth.dto.RegisterRequest;
import com.leavemgt.auth.dto.ResetPasswordTokenRequest;
import com.leavemgt.auth.service.AuthService;
import com.leavemgt.common.dto.ApiResponse;
import com.leavemgt.identity.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    @Value("${app.security.trusted-proxies:}")
    private String trustedProxiesConfig = "";

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    private static final java.util.regex.Pattern IP_PATTERN = java.util.regex.Pattern.compile(
            "^([0-9]{1,3}\\.){3}[0-9]{1,3}$|^([0-9a-fA-F]{0,4}:){1,7}[0-9a-fA-F]{0,4}$"
    );

    @GetMapping("/ping")
    public ResponseEntity<ApiResponse<Map<String, String>>> ping() {
        return ResponseEntity.ok(ApiResponse.success(Map.of("status", "UP"), "Service operational"));
    }

    @GetMapping("/bootstrap-status")
    public ResponseEntity<ApiResponse<Map<String, Boolean>>> bootstrapStatus() {
        boolean requiresInitialAdmin = authService.isInitialSetupRequired();
        return ResponseEntity.ok(ApiResponse.success(
                Map.of("requiresInitialAdmin", requiresInitialAdmin)
        ));
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<Map<String, Object>>> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest) {
        User registeredUser = authService.register(request, getClientIp(httpRequest));
        java.util.List<String> roleNames = registeredUser.getRoles().stream()
                .map(com.leavemgt.identity.entity.Role::getName)
                .toList();

        String message = "ACTIVE".equalsIgnoreCase(registeredUser.getStatus())
                ? "Registration completed successfully."
                : "Registration submitted successfully. Your account is pending HR verification and will be activated once approved by HR.";

        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED).body(ApiResponse.success(
                Map.of(
                        "id", registeredUser.getId().toString(),
                        "employeeCode", registeredUser.getEmployeeCode(),
                        "email", registeredUser.getEmail(),
                        "status", registeredUser.getStatus(),
                        "roles", roleNames,
                        "assignedRole", roleNames.isEmpty() ? "EMPLOYEE" : roleNames.get(0)
                ),
                message
        ));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request,
                                                           HttpServletRequest httpRequest) {
        String clientIp = getClientIp(httpRequest);
        AuthResponse response = authService.login(request, clientIp);
        return ResponseEntity.ok(ApiResponse.success(response, "Login successful"));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<AuthResponse>> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        AuthResponse response = authService.refreshToken(request);
        return ResponseEntity.ok(ApiResponse.success(response, "Token refreshed successfully"));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestBody(required = false) RefreshTokenRequest request) {
        if (request != null) {
            authService.logout(request);
        }
        return ResponseEntity.ok(ApiResponse.success(null, "Logged out successfully"));
    }

    @PostMapping("/change-password")
    public ResponseEntity<ApiResponse<Void>> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        if (authentication == null || !(authentication.getPrincipal() instanceof UUID userId)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Unauthorized"));
        }
        authService.changePassword(userId, request, getClientIp(httpRequest));
        return ResponseEntity.ok(ApiResponse.success(null, "Password changed successfully. Please sign in again on other devices."));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse<Void>> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request,
            HttpServletRequest httpRequest) {
        authService.forgotPassword(request, getClientIp(httpRequest));
        return ResponseEntity.ok(ApiResponse.success(null,
                "If an active account exists for that email, password reset instructions have been issued."));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @Valid @RequestBody ResetPasswordTokenRequest request,
            HttpServletRequest httpRequest) {
        authService.resetPasswordWithToken(request, getClientIp(httpRequest));
        return ResponseEntity.ok(ApiResponse.success(null,
                "Password has been reset successfully. You can now sign in with your new password."));
    }

    private String getClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = request.getRemoteAddr();
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return "unknown";
        }
        remoteAddr = remoteAddr.trim();

        // Only inspect X-Forwarded-For when the immediate TCP peer is an explicitly configured trusted proxy
        if (isTrustedProxy(remoteAddr)) {
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                String[] parts = xff.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = parts[i].trim();
                    if (candidate.isEmpty() || candidate.length() > 45 || !IP_PATTERN.matcher(candidate).matches()) {
                        continue;
                    }
                    if (!isTrustedProxy(candidate)) {
                        return candidate;
                    }
                }
            }
        }

        return remoteAddr.length() <= 45 ? remoteAddr : "unknown";
    }

    private boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isBlank() || trustedProxiesConfig == null || trustedProxiesConfig.isBlank()) {
            return false;
        }
        List<String> entries = Arrays.stream(trustedProxiesConfig.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        for (String entry : entries) {
            if (matchesIpOrCidr(ip, entry)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesIpOrCidr(String ip, String entry) {
        try {
            if (!entry.contains("/")) {
                return InetAddress.getByName(ip).equals(InetAddress.getByName(entry));
            }
            String[] parts = entry.split("/", 2);
            InetAddress targetAddr = InetAddress.getByName(ip);
            InetAddress networkAddr = InetAddress.getByName(parts[0].trim());
            byte[] targetBytes = targetAddr.getAddress();
            byte[] networkBytes = networkAddr.getAddress();
            if (targetBytes.length != networkBytes.length) {
                return false;
            }
            int prefixLen = Integer.parseInt(parts[1].trim());
            int fullBytes = prefixLen / 8;
            int remainingBits = prefixLen % 8;
            for (int i = 0; i < fullBytes && i < targetBytes.length; i++) {
                if (targetBytes[i] != networkBytes[i]) {
                    return false;
                }
            }
            if (remainingBits > 0 && fullBytes < targetBytes.length) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (targetBytes[fullBytes] & mask) == (networkBytes[fullBytes] & mask);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
