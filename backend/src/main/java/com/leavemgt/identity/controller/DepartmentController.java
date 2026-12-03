package com.leavemgt.identity.controller;

import com.leavemgt.common.dto.ApiResponse;
import com.leavemgt.identity.dto.DepartmentRequest;
import com.leavemgt.identity.entity.Department;
import com.leavemgt.identity.repository.DepartmentRepository;
import com.leavemgt.platform.service.AuditLogService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/identity/departments")
public class DepartmentController {

    private final DepartmentRepository departmentRepository;

    @Autowired(required = false)
    private AuditLogService auditLogService;

    public DepartmentController(DepartmentRepository departmentRepository) {
        this.departmentRepository = departmentRepository;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<Department>>> getAllDepartments() {
        List<Department> departments = departmentRepository.findAll();
        return ResponseEntity.ok(ApiResponse.success(departments));
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('ROLE_HR_ADMIN', 'HR_ADMIN')")
    public ResponseEntity<ApiResponse<Department>> createDepartment(
            @Valid @RequestBody DepartmentRequest request,
            Authentication authentication) {
        String name = request.getName().trim();
        String code = request.getCode().trim().toUpperCase();

        if (departmentRepository.findByName(name).isPresent()) {
            throw new IllegalArgumentException("Department with name '" + name + "' already exists");
        }
        if (departmentRepository.findByCode(code).isPresent()) {
            throw new IllegalArgumentException("Department with code '" + code + "' already exists");
        }

        Department dept = Department.builder()
                .name(name)
                .code(code)
                .managerId(request.getManagerId())
                .build();
        Department saved = departmentRepository.save(dept);

        if (auditLogService != null) {
            UUID adminId = (authentication != null && authentication.getPrincipal() instanceof UUID uuid) ? uuid : null;
            auditLogService.log(adminId, "HR_ADMIN", "DEPARTMENT_CREATED", "DEPARTMENT",
                    saved.getId().toString(), "Created department " + saved.getName() + " (" + saved.getCode() + ")", null);
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(saved, "Department created successfully"));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_HR_ADMIN', 'HR_ADMIN')")
    public ResponseEntity<ApiResponse<Department>> updateDepartment(
            @PathVariable("id") UUID id,
            @Valid @RequestBody DepartmentRequest request,
            Authentication authentication) {
        Department dept = departmentRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Department not found with ID: " + id));

        String name = request.getName().trim();
        String code = request.getCode().trim().toUpperCase();

        departmentRepository.findByName(name)
                .filter(existing -> !existing.getId().equals(id))
                .ifPresent(existing -> {
                    throw new IllegalArgumentException("Department with name '" + name + "' already exists");
                });
        departmentRepository.findByCode(code)
                .filter(existing -> !existing.getId().equals(id))
                .ifPresent(existing -> {
                    throw new IllegalArgumentException("Department with code '" + code + "' already exists");
                });

        dept.setName(name);
        dept.setCode(code);
        dept.setManagerId(request.getManagerId());
        Department saved = departmentRepository.save(dept);

        if (auditLogService != null) {
            UUID adminId = (authentication != null && authentication.getPrincipal() instanceof UUID uuid) ? uuid : null;
            auditLogService.log(adminId, "HR_ADMIN", "DEPARTMENT_UPDATED", "DEPARTMENT",
                    saved.getId().toString(), "Updated department " + saved.getName() + " (" + saved.getCode() + ")", null);
        }

        return ResponseEntity.ok(ApiResponse.success(saved, "Department updated successfully"));
    }
}
