package com.leavemgt.leave.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubmitLeaveRequest {

    @NotNull(message = "Leave type ID is required")
    private UUID leaveTypeId;

    @NotNull(message = "Start date is required")
    private LocalDate startDate;

    @NotNull(message = "End date is required")
    private LocalDate endDate;

    @NotBlank(message = "Reason is required")
    private String reason;

    private String attachmentUrl;

    @jakarta.validation.constraints.Size(max = 100, message = "Document type must not exceed 100 characters")
    private String documentType;

    @jakarta.validation.constraints.Size(max = 100, message = "Document number must not exceed 100 characters")
    private String documentNumber;

    private LocalDate medicalCertIssueDate;

    private Boolean isHalfDay;

    private String halfDayPeriod; // "MORNING" or "AFTERNOON"

    private UUID delegateId;

    /**
     * Optional target employee ID when a Line Manager or HR Admin
     * submits a leave application on behalf of an employee.
     */
    private UUID employeeId;
}
