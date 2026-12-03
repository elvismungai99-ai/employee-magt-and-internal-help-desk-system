package com.leavemgt.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.leavemgt.common.validation.StrongPassword;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RegisterRequest {

    @NotBlank(message = "First name is required")
    @Size(max = 100)
    private String firstName;

    @NotBlank(message = "Last name is required")
    @Size(max = 100)
    private String lastName;

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    private String email;

    @NotBlank(message = "Password is required")
    @StrongPassword
    private String password;

    private String phone;
    private String jobTitle;
    private String gender;
    private UUID departmentId;

    // Optional user-dictated role or roles (e.g. EMPLOYEE, LINE_MANAGER, SUPPORT_AGENT, HR_ADMIN)
    private String role;
    private List<String> roles;
}
