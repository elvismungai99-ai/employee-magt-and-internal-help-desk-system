package com.leavemgt.leave.service;

import com.leavemgt.leave.dto.CreateLeaveTypeRequest;
import com.leavemgt.leave.dto.LeaveTypeDto;
import com.leavemgt.leave.entity.LeaveType;
import com.leavemgt.leave.repository.LeaveTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class LeaveTypeService {

    private final LeaveTypeRepository leaveTypeRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

    public LeaveTypeService(LeaveTypeRepository leaveTypeRepository) {
        this.leaveTypeRepository = leaveTypeRepository;
    }

    @Transactional(readOnly = true)
    public List<LeaveTypeDto> getActiveLeaveTypes() {
        return leaveTypeRepository.findAllByIsActiveTrue().stream()
                .map(this::mapToDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<LeaveTypeDto> getAllLeaveTypes() {
        return leaveTypeRepository.findAll().stream()
                .map(this::mapToDto)
                .collect(Collectors.toList());
    }

    @Transactional
    public LeaveTypeDto createLeaveType(CreateLeaveTypeRequest request) {
        if (leaveTypeRepository.existsByCode(request.getCode().toUpperCase().trim())) {
            throw new IllegalArgumentException("Leave type code already exists: " + request.getCode());
        }
        if (leaveTypeRepository.existsByName(request.getName().trim())) {
            throw new IllegalArgumentException("Leave type name already exists: " + request.getName());
        }

        String normalizedEligibleGender = request.getEligibleGender() != null && !request.getEligibleGender().isBlank()
                ? request.getEligibleGender().trim().toUpperCase()
                : null;
        if (normalizedEligibleGender != null && !"FEMALE".equals(normalizedEligibleGender) && !"MALE".equals(normalizedEligibleGender)) {
            throw new IllegalArgumentException("eligibleGender must be FEMALE or MALE when specified");
        }

        LeaveType leaveType = LeaveType.builder()
                .name(request.getName().trim())
                .code(request.getCode().toUpperCase().trim())
                .description(request.getDescription())
                .isPaid(request.getIsPaid() != null ? request.getIsPaid() : true)
                .requiresAttachment(request.getRequiresAttachment() != null ? request.getRequiresAttachment() : false)
                .isEncashable(request.getIsEncashable() != null ? request.getIsEncashable() : false)
                .eligibleGender(normalizedEligibleGender)
                .isActive(true)
                .build();

        LeaveType saved = leaveTypeRepository.save(leaveType);
        if (auditLogService != null) {
            auditLogService.log(null, "HR_ADMIN", "LEAVE_TYPE_CREATED", "LEAVE_TYPE", saved.getId().toString(),
                    "Created leave type " + saved.getName() + " (" + saved.getCode() + ")", null);
        }
        return mapToDto(saved);
    }

    @Transactional
    public LeaveTypeDto deactivateLeaveType(UUID id) {
        LeaveType leaveType = leaveTypeRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Leave type not found with ID: " + id));
        leaveType.setIsActive(false);
        LeaveType saved = leaveTypeRepository.save(leaveType);
        if (auditLogService != null) {
            auditLogService.log(null, "HR_ADMIN", "LEAVE_TYPE_DEACTIVATED", "LEAVE_TYPE", saved.getId().toString(),
                    "Deactivated leave type " + saved.getName() + " (" + saved.getCode() + ")", null);
        }
        return mapToDto(saved);
    }

    public LeaveTypeDto mapToDto(LeaveType lt) {
        return LeaveTypeDto.builder()
                .id(lt.getId())
                .name(lt.getName())
                .code(lt.getCode())
                .description(lt.getDescription())
                .isPaid(lt.getIsPaid())
                .requiresAttachment(lt.getRequiresAttachment())
                .isEncashable(Boolean.TRUE.equals(lt.getIsEncashable()))
                .eligibleGender(lt.getEligibleGender())
                .isActive(lt.getIsActive())
                .build();
    }
}
