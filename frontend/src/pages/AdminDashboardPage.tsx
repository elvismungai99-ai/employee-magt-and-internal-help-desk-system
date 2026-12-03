import React, { useState, useEffect, useRef } from 'react';
import { adminApi } from '../api/adminApi';
import { getApiErrorMessage, validateStrongPassword } from '../api/client';
import { leaveApi } from '../api/leaveApi';
import { helpdeskApi } from '../api/helpdeskApi';
import { useAuth } from '../context/AuthContext';
import {
  AccrualRunResult,
  EventOutboxItem,
  PageResponse,
  SlaMonitorRunResult,
  UserProfile,
  CompOffRequest,
  LeaveEncashmentRequest,
  ExecutiveAnalyticsSummary,
  AuditLogItem,
  Department,
  LeaveType,
  LeavePolicy,
  LeaveBalance,
  SupportQueue,
  QueueMember,
  SlaPolicy,
  TicketCategory,
} from '../types';
import { formatDate, formatDateTime, formatDays } from '../utils/dateFormat';
import { Modal } from '../components/Modal';
import { Alert } from '../components/Alert';
import { ConfirmModal } from '../components/ConfirmModal';
import { TableSkeleton } from '../components/Skeleton';
import {
  Search,
  RefreshCw,
  Download,
  Check,
  X,
  FileSpreadsheet,
  Star,
  ShieldCheck,
  ShieldAlert,
  Plus,
  Pencil,
  Users,
  Sliders,
  UserX,
  Eye,
  EyeOff,
} from 'lucide-react';

export const AdminDashboardPage: React.FC = () => {
  const { user: currentUser } = useAuth();
  const [lastAccrual, setLastAccrual] = useState<AccrualRunResult | null>(null);
  const [lastSla, setLastSla] = useState<SlaMonitorRunResult | null>(null);
  const [outboxPage, setOutboxPage] = useState<PageResponse<EventOutboxItem> | null>(null);
  const [currentPage, setCurrentPage] = useState<number>(0);
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [isRefreshing, setIsRefreshing] = useState<boolean>(false);
  const [isCheckingSla, setIsCheckingSla] = useState<boolean>(false);

  const hierarchyFormRef = useRef<HTMLDivElement>(null);
  const managerSelectRef = useRef<HTMLSelectElement>(null);

  // Generic Confirmation Dialog State
  const [confirmAction, setConfirmAction] = useState<{
    isOpen: boolean;
    title: string;
    message: string;
    variant: 'danger' | 'warning' | 'primary';
    confirmLabel: string;
    onConfirm: () => Promise<void> | void;
  } | null>(null);
  const [isConfirmLoading, setIsConfirmLoading] = useState(false);

  // Pending Employee Registrations
  const [pendingUsers, setPendingUsers] = useState<UserProfile[]>([]);
  const [selectedPendingUser, setSelectedPendingUser] = useState<UserProfile | null>(null);
  const [isApproveModalOpen, setIsApproveModalOpen] = useState(false);
  const [approvalManagerId, setApprovalManagerId] = useState('');
  const [approvalQueueIds, setApprovalQueueIds] = useState<string[]>([]);
  const [isProcessingApproval, setIsProcessingApproval] = useState(false);

  // Hierarchy Assignment State
  const [users, setUsers] = useState<UserProfile[]>([]);
  const [adminUserSearch, setAdminUserSearch] = useState<string>('');
  const [adminUserStatusFilter, setAdminUserStatusFilter] = useState<string>('');
  const [assignForm, setAssignForm] = useState({
    employeeId: '',
    managerId: '',
  });
  const [isAssigning, setIsAssigning] = useState(false);

  // Manual Trigger Modal
  const [isTriggerModalOpen, setIsTriggerModalOpen] = useState(false);
  const [triggerYear, setTriggerYear] = useState<number>(new Date().getFullYear());
  const [triggerMonth, setTriggerMonth] = useState<number>(new Date().getMonth() + 1);
  const [isTriggering, setIsTriggering] = useState(false);

  // Payload Viewer Modal
  const [selectedEvent, setSelectedEvent] = useState<EventOutboxItem | null>(null);

  // Pending Comp-Off & Encashment claims (Step 4 & Step 8)
  const [pendingCompOffs, setPendingCompOffs] = useState<CompOffRequest[]>([]);
  const [pendingEncashments, setPendingEncashments] = useState<LeaveEncashmentRequest[]>([]);
  const [isExportingCsv, setIsExportingCsv] = useState<string | null>(null);

  // Decision Modal State for Comp-Off & Encashment
  const [compOffDecision, setCompOffDecision] = useState<{ id: string; action: 'APPROVE' | 'REJECT'; employeeName: string } | null>(null);
  const [encashDecision, setEncashDecision] = useState<{ id: string; action: 'APPROVE' | 'REJECT'; employeeName: string } | null>(null);
  const [decisionComments, setDecisionComments] = useState<string>('');
  const [isProcessingDecision, setIsProcessingDecision] = useState<boolean>(false);

  // Executive Analytics, Helpdesk Taxonomy, Departments, Leave Catalog & Audit State
  const [executiveSummary, setExecutiveSummary] = useState<ExecutiveAnalyticsSummary | null>(null);
  const [departments, setDepartments] = useState<Department[]>([]);
  const [leaveTypes, setLeaveTypes] = useState<LeaveType[]>([]);
  const [leavePolicies, setLeavePolicies] = useState<LeavePolicy[]>([]);
  const [queues, setQueues] = useState<SupportQueue[]>([]);
  const [categories, setCategories] = useState<TicketCategory[]>([]);
  const [slaPolicies, setSlaPolicies] = useState<SlaPolicy[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogItem[]>([]);
  const [auditActorFilter, setAuditActorFilter] = useState<string>('');
  const [auditActionFilter, setAuditActionFilter] = useState<string>('');
  const [activeAdminTab, setActiveAdminTab] = useState<'PEOPLE' | 'LEAVE' | 'HELPDESK' | 'REPORTS' | 'SYSTEM'>('PEOPLE');

  // Create / Edit User Modals
  const [isCreateUserOpen, setIsCreateUserOpen] = useState(false);
  const [createUserForm, setCreateUserForm] = useState({
    firstName: '',
    lastName: '',
    email: '',
    password: '',
    jobTitle: '',
    phone: '',
    gender: '',
    departmentId: '',
    roleName: 'EMPLOYEE',
    managerId: '',
    queueIds: [] as string[],
  });
  const [isCreatingUser, setIsCreatingUser] = useState(false);
  const [createUserError, setCreateUserError] = useState<string | null>(null);
  const [showCreatePassword, setShowCreatePassword] = useState(false);

  const [editingUser, setEditingUser] = useState<UserProfile | null>(null);
  const [editUserForm, setEditUserForm] = useState({
    firstName: '',
    lastName: '',
    jobTitle: '',
    phone: '',
    gender: '',
    departmentId: '',
    roleName: 'EMPLOYEE',
  });
  const [isSavingUserEdit, setIsSavingUserEdit] = useState(false);

  // Balance Adjustment Modal
  const [balanceTargetUser, setBalanceTargetUser] = useState<UserProfile | null>(null);
  const [userBalances, setUserBalances] = useState<LeaveBalance[]>([]);
  const [isLoadingBalances, setIsLoadingBalances] = useState(false);
  const [adjustForm, setAdjustForm] = useState({
    balanceId: '',
    transactionType: 'MANUAL_ADJUSTMENT' as 'MANUAL_ADJUSTMENT' | 'DEDUCTION' | 'REVERSAL' | 'CARRYOVER_RESET',
    amountDays: '1',
    description: '',
  });
  const [isAdjustingBalance, setIsAdjustingBalance] = useState(false);

  // Department Modal
  const [deptModalOpen, setDeptModalOpen] = useState(false);
  const [editingDept, setEditingDept] = useState<Department | null>(null);
  const [deptForm, setDeptForm] = useState({ name: '', code: '' });
  const [isSavingDept, setIsSavingDept] = useState(false);

  // Leave Type & Policy Modals
  const [leaveTypeModalOpen, setLeaveTypeModalOpen] = useState(false);
  const [leaveTypeForm, setLeaveTypeForm] = useState({
    name: '',
    code: '',
    description: '',
    isPaid: true,
    requiresAttachment: false,
    isEncashable: false,
    eligibleGender: '',
  });
  const [isSavingLeaveType, setIsSavingLeaveType] = useState(false);

  const [policyModalOpen, setPolicyModalOpen] = useState(false);
  const [policyForm, setPolicyForm] = useState({
    leaveTypeId: '',
    policyName: '',
    effectiveYear: new Date().getFullYear(),
    annualAllowance: '21',
    monthlyAccrualRate: '0',
    maxCarryoverDays: '7',
    carryoverExpiryMonths: '3',
  });
  const [isSavingPolicy, setIsSavingPolicy] = useState(false);

  // Helpdesk Admin Modals (Queue, Members, Category, SLA Policy)
  const [queueModalOpen, setQueueModalOpen] = useState(false);
  const [queueForm, setQueueForm] = useState({ name: '', description: '', emailAlias: '' });
  const [isSavingQueue, setIsSavingQueue] = useState(false);

  const [membersModalQueue, setMembersModalQueue] = useState<SupportQueue | null>(null);
  const [queueMembers, setQueueMembers] = useState<QueueMember[]>([]);
  const [isLoadingMembers, setIsLoadingMembers] = useState(false);
  const [memberAddUserId, setMemberAddUserId] = useState('');

  const [categoryModalOpen, setCategoryModalOpen] = useState(false);
  const [categoryForm, setCategoryForm] = useState({
    name: '',
    code: '',
    description: '',
    defaultPriority: 'MEDIUM',
    defaultQueueId: '',
  });
  const [isSavingCategory, setIsSavingCategory] = useState(false);

  const [slaModalOpen, setSlaModalOpen] = useState(false);
  const [editingSla, setEditingSla] = useState<SlaPolicy | null>(null);
  const [slaForm, setSlaForm] = useState({
    name: '',
    priority: 'MEDIUM',
    firstResponseTargetMinutes: '60',
    resolutionTargetMinutes: '480',
  });
  const [isSavingSla, setIsSavingSla] = useState(false);

  // Account Recovery State (Unlock & Reset Password)
  const [resetPwdUser, setResetPwdUser] = useState<UserProfile | null>(null);
  const [resetPwdValue, setResetPwdValue] = useState<string>('');
  const [isResettingPwd, setIsResettingPwd] = useState<boolean>(false);
  const [resetPwdError, setResetPwdError] = useState<string | null>(null);
  const [unlockingUserId, setUnlockingUserId] = useState<string | null>(null);

  // Feedback Alert
  const [pageAlert, setPageAlert] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  const loadAdminData = async (silent: boolean = false) => {
    const isSilent = silent === true;
    if (!isSilent) {
      setIsLoading(true);
    }
    try {
      const [
        accrualRes,
        slaRes,
        outboxRes,
        usersRes,
        pendingRes,
        compOffRes,
        encashRes,
        execRes,
        auditRes,
        queuesRes,
        categoriesRes,
        deptsRes,
        leaveTypesRes,
        policiesRes,
        slaPoliciesRes,
      ] = await Promise.all([
        adminApi.getLastAccrualRun().catch(() => null),
        adminApi.getLastSlaMonitorRun().catch(() => null),
        adminApi.getOutboxEvents(currentPage, 15, statusFilter || undefined).catch(() => null),
        adminApi.getAllUsers().catch(() => []),
        adminApi.getPendingApprovals().catch(() => []),
        leaveApi.getPendingCompOffRequests().catch(() => []),
        leaveApi.getPendingEncashmentRequests().catch(() => []),
        adminApi.getExecutiveSummary().catch(() => null),
        adminApi.getAuditLogs().catch(() => []),
        helpdeskApi.getQueues().catch(() => []),
        helpdeskApi.getCategories().catch(() => []),
        adminApi.getDepartments().catch(() => []),
        leaveApi.getLeaveTypes().catch(() => []),
        leaveApi.getPolicies().catch(() => []),
        helpdeskApi.getSlaPolicies().catch(() => []),
      ]);

      if (accrualRes) setLastAccrual(accrualRes);
      if (slaRes) setLastSla(slaRes);
      if (outboxRes) setOutboxPage(outboxRes);
      if (usersRes && Array.isArray(usersRes)) setUsers(usersRes);
      if (pendingRes && Array.isArray(pendingRes)) setPendingUsers(pendingRes);
      if (compOffRes && Array.isArray(compOffRes)) setPendingCompOffs(compOffRes);
      if (encashRes && Array.isArray(encashRes)) setPendingEncashments(encashRes);
      if (execRes) setExecutiveSummary(execRes);
      if (Array.isArray(queuesRes)) setQueues(queuesRes);
      if (Array.isArray(categoriesRes)) setCategories(categoriesRes);
      if (Array.isArray(deptsRes)) setDepartments(deptsRes);
      if (Array.isArray(leaveTypesRes)) setLeaveTypes(leaveTypesRes);
      if (Array.isArray(policiesRes)) setLeavePolicies(policiesRes);
      if (Array.isArray(slaPoliciesRes)) setSlaPolicies(slaPoliciesRes);
      if (auditRes) {
        if (Array.isArray(auditRes)) {
          setAuditLogs(auditRes);
        } else if ((auditRes as any).content && Array.isArray((auditRes as any).content)) {
          setAuditLogs((auditRes as any).content);
        } else {
          setAuditLogs([]);
        }
      }
    } catch (err: any) {
      if (!isSilent) {
        setPageAlert({
          type: 'error',
          message: err.response?.data?.message || 'Failed to load admin telemetry.',
        });
      }
    } finally {
      if (!isSilent) {
        setIsLoading(false);
      }
    }
  };

  const handleCreateUserSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setCreateUserError(null);

    const trimmedFirst = createUserForm.firstName.trim();
    const trimmedLast = createUserForm.lastName.trim();
    const trimmedEmail = createUserForm.email.trim();
    if (!trimmedFirst || !trimmedLast) {
      setCreateUserError('First name and last name are required.');
      return;
    }
    if (!trimmedEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail)) {
      setCreateUserError('Please enter a valid work email address.');
      return;
    }
    const passwordCheckError = validateStrongPassword(createUserForm.password);
    if (passwordCheckError) {
      setCreateUserError(passwordCheckError);
      return;
    }

    setIsCreatingUser(true);
    try {
      await adminApi.createUser({
        firstName: trimmedFirst,
        lastName: trimmedLast,
        email: trimmedEmail,
        password: createUserForm.password,
        jobTitle: createUserForm.jobTitle.trim() || undefined,
        phone: createUserForm.phone.trim() || undefined,
        gender: createUserForm.gender || undefined,
        departmentId: createUserForm.departmentId || undefined,
        roleName: createUserForm.roleName,
        managerId: createUserForm.managerId || undefined,
        queueIds: createUserForm.queueIds.length > 0 ? createUserForm.queueIds : undefined,
      });
      setPageAlert({
        type: 'success',
        message: `Employee account created for ${trimmedEmail} and leave balances initialized.`,
      });
      setIsCreateUserOpen(false);
      setCreateUserError(null);
      setShowCreatePassword(false);
      setCreateUserForm({
        firstName: '',
        lastName: '',
        email: '',
        password: '',
        jobTitle: '',
        phone: '',
        gender: '',
        departmentId: '',
        roleName: 'EMPLOYEE',
        managerId: '',
        queueIds: [],
      });
      await loadAdminData(true);
    } catch (err: any) {
      setCreateUserError(getApiErrorMessage(err, 'Failed to create user account.'));
    } finally {
      setIsCreatingUser(false);
    }
  };

  const openEditUserModal = (target: UserProfile) => {
    setEditingUser(target);
    setEditUserForm({
      firstName: target.firstName || '',
      lastName: target.lastName || '',
      jobTitle: target.jobTitle || '',
      phone: target.phone || '',
      gender: target.gender || '',
      departmentId: target.department?.id || '',
      roleName: target.roles?.[0] || 'EMPLOYEE',
    });
  };

  const handleSaveUserEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!editingUser) return;
    setIsSavingUserEdit(true);
    try {
      await adminApi.updateUser(editingUser.id, {
        firstName: editUserForm.firstName.trim(),
        lastName: editUserForm.lastName.trim(),
        jobTitle: editUserForm.jobTitle.trim(),
        phone: editUserForm.phone.trim(),
        gender: editUserForm.gender || 'UNSPECIFIED',
        departmentId: editUserForm.departmentId || undefined,
        clearDepartment: !editUserForm.departmentId,
        roleName: editUserForm.roleName,
      });
      setPageAlert({
        type: 'success',
        message: `Updated employee profile and permissions for ${editingUser.email}.`,
      });
      setEditingUser(null);
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to update user profile.',
      });
    } finally {
      setIsSavingUserEdit(false);
    }
  };

  const handleDeactivateUser = (target: UserProfile) => {
    setConfirmAction({
      isOpen: true,
      title: 'Deactivate Employee (Leaver)',
      message: `Deactivate ${target.fullName || target.email}? This immediately blocks sign-in, revokes all active sessions, removes support queue membership, returns open tickets to queue, and closes reporting hierarchy links.`,
      variant: 'danger',
      confirmLabel: 'Deactivate Account',
      onConfirm: async () => {
        setIsConfirmLoading(true);
        try {
          await adminApi.deactivateUser(target.id);
          setPageAlert({
            type: 'success',
            message: `${target.fullName || target.email} has been deactivated and sessions revoked.`,
          });
          setConfirmAction(null);
          await loadAdminData(true);
        } catch (err: any) {
          setPageAlert({
            type: 'error',
            message: err.response?.data?.message || 'Failed to deactivate user.',
          });
        } finally {
          setIsConfirmLoading(false);
        }
      },
    });
  };

  const handleOpenBalancesModal = async (target: UserProfile) => {
    setBalanceTargetUser(target);
    setUserBalances([]);
    setIsLoadingBalances(true);
    try {
      const bals = await leaveApi.getUserBalances(target.id);
      setUserBalances(bals);
      setAdjustForm({
        balanceId: bals[0]?.id || '',
        transactionType: 'MANUAL_ADJUSTMENT',
        amountDays: '1',
        description: '',
      });
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to load user leave balances.',
      });
    } finally {
      setIsLoadingBalances(false);
    }
  };

  const handleSubmitAdjustBalance = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!adjustForm.balanceId) return;
    setIsAdjustingBalance(true);
    try {
      await leaveApi.adjustBalance(adjustForm.balanceId, {
        transactionType: adjustForm.transactionType,
        amountDays: Number(adjustForm.amountDays),
        description: adjustForm.description.trim(),
      });
      setPageAlert({
        type: 'success',
        message: `Leave balance updated for ${balanceTargetUser?.email}.`,
      });
      if (balanceTargetUser) {
        const refreshed = await leaveApi.getUserBalances(balanceTargetUser.id);
        setUserBalances(refreshed);
      }
      setAdjustForm((prev) => ({ ...prev, description: '' }));
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to adjust leave balance.',
      });
    } finally {
      setIsAdjustingBalance(false);
    }
  };

  const handleSaveDepartment = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSavingDept(true);
    try {
      if (editingDept) {
        await adminApi.updateDepartment(editingDept.id, {
          name: deptForm.name.trim(),
          code: deptForm.code.trim().toUpperCase(),
        });
        setPageAlert({ type: 'success', message: `Department "${deptForm.name}" updated.` });
      } else {
        await adminApi.createDepartment({
          name: deptForm.name.trim(),
          code: deptForm.code.trim().toUpperCase(),
        });
        setPageAlert({ type: 'success', message: `Department "${deptForm.name}" created.` });
      }
      setDeptModalOpen(false);
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to save department.',
      });
    } finally {
      setIsSavingDept(false);
    }
  };

  const handleCreateLeaveTypeSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSavingLeaveType(true);
    try {
      await leaveApi.createLeaveType({
        name: leaveTypeForm.name.trim(),
        code: leaveTypeForm.code.trim().toUpperCase(),
        description: leaveTypeForm.description.trim() || undefined,
        isPaid: leaveTypeForm.isPaid,
        requiresAttachment: leaveTypeForm.requiresAttachment,
        isEncashable: leaveTypeForm.isEncashable,
        eligibleGender: leaveTypeForm.eligibleGender || undefined,
      });
      setPageAlert({ type: 'success', message: `Leave type "${leaveTypeForm.name}" created.` });
      setLeaveTypeModalOpen(false);
      setLeaveTypeForm({
        name: '',
        code: '',
        description: '',
        isPaid: true,
        requiresAttachment: false,
        isEncashable: false,
        eligibleGender: '',
      });
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to create leave type.',
      });
    } finally {
      setIsSavingLeaveType(false);
    }
  };

  const handleDeactivateLeaveType = (lt: LeaveType) => {
    setConfirmAction({
      isOpen: true,
      title: 'Deactivate Leave Type',
      message: `Deactivate "${lt.name}" (${lt.code})? Employees will no longer be able to submit new requests for this leave type.`,
      variant: 'warning',
      confirmLabel: 'Deactivate',
      onConfirm: async () => {
        setIsConfirmLoading(true);
        try {
          await leaveApi.deactivateLeaveType(lt.id);
          setPageAlert({ type: 'success', message: `Leave type "${lt.name}" deactivated.` });
          setConfirmAction(null);
          await loadAdminData(true);
        } catch (err: any) {
          setPageAlert({
            type: 'error',
            message: err.response?.data?.message || 'Failed to deactivate leave type.',
          });
        } finally {
          setIsConfirmLoading(false);
        }
      },
    });
  };

  const handleSavePolicySubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSavingPolicy(true);
    try {
      await leaveApi.createOrUpdatePolicy({
        leaveTypeId: policyForm.leaveTypeId,
        policyName: policyForm.policyName.trim(),
        effectiveYear: Number(policyForm.effectiveYear),
        annualAllowance: Number(policyForm.annualAllowance),
        monthlyAccrualRate: Number(policyForm.monthlyAccrualRate),
        maxCarryoverDays: Number(policyForm.maxCarryoverDays),
        carryoverExpiryMonths: Number(policyForm.carryoverExpiryMonths),
      });
      setPageAlert({ type: 'success', message: `Leave policy "${policyForm.policyName}" saved.` });
      setPolicyModalOpen(false);
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to save leave policy.',
      });
    } finally {
      setIsSavingPolicy(false);
    }
  };

  const handleCreateQueueSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSavingQueue(true);
    try {
      await helpdeskApi.createQueue({
        name: queueForm.name.trim(),
        description: queueForm.description.trim() || undefined,
        emailAlias: queueForm.emailAlias.trim() || undefined,
      });
      setPageAlert({ type: 'success', message: `Support queue "${queueForm.name}" created.` });
      setQueueModalOpen(false);
      setQueueForm({ name: '', description: '', emailAlias: '' });
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to create support queue.',
      });
    } finally {
      setIsSavingQueue(false);
    }
  };

  const handleOpenQueueMembers = async (queue: SupportQueue) => {
    setMembersModalQueue(queue);
    setMemberAddUserId('');
    setIsLoadingMembers(true);
    try {
      const list = await helpdeskApi.getQueueMembers(queue.id);
      setQueueMembers(list);
    } catch {
      setQueueMembers([]);
    } finally {
      setIsLoadingMembers(false);
    }
  };

  const handleAddQueueMember = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!membersModalQueue || !memberAddUserId) return;
    try {
      await helpdeskApi.addQueueMember(membersModalQueue.id, memberAddUserId);
      setMemberAddUserId('');
      const list = await helpdeskApi.getQueueMembers(membersModalQueue.id);
      setQueueMembers(list);
      setPageAlert({ type: 'success', message: `Agent added to ${membersModalQueue.name}.` });
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to add agent to queue.',
      });
    }
  };

  const handleRemoveQueueMember = async (agentUserId: string) => {
    if (!membersModalQueue) return;
    try {
      await helpdeskApi.removeQueueMember(membersModalQueue.id, agentUserId);
      const list = await helpdeskApi.getQueueMembers(membersModalQueue.id);
      setQueueMembers(list);
      setPageAlert({ type: 'success', message: `Agent removed from ${membersModalQueue.name}.` });
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to remove agent from queue.',
      });
    }
  };

  const handleCreateCategorySubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSavingCategory(true);
    try {
      await helpdeskApi.createCategory({
        name: categoryForm.name.trim(),
        code: categoryForm.code.trim().toUpperCase(),
        description: categoryForm.description.trim() || undefined,
        defaultPriority: categoryForm.defaultPriority,
        defaultQueueId: categoryForm.defaultQueueId || undefined,
      });
      setPageAlert({ type: 'success', message: `Category "${categoryForm.name}" created.` });
      setCategoryModalOpen(false);
      setCategoryForm({ name: '', code: '', description: '', defaultPriority: 'MEDIUM', defaultQueueId: '' });
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to create ticket category.',
      });
    } finally {
      setIsSavingCategory(false);
    }
  };

  const handleSaveSlaSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSavingSla(true);
    try {
      const payload = {
        name: slaForm.name.trim(),
        priority: slaForm.priority,
        firstResponseTargetMinutes: Number(slaForm.firstResponseTargetMinutes),
        resolutionTargetMinutes: Number(slaForm.resolutionTargetMinutes),
      };
      if (editingSla) {
        await helpdeskApi.updateSlaPolicy(editingSla.id, payload);
        setPageAlert({ type: 'success', message: `SLA policy "${slaForm.name}" updated.` });
      } else {
        await helpdeskApi.createSlaPolicy(payload);
        setPageAlert({ type: 'success', message: `SLA policy "${slaForm.name}" created.` });
      }
      setSlaModalOpen(false);
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to save SLA policy.',
      });
    } finally {
      setIsSavingSla(false);
    }
  };

  const handleUnlockUser = async (targetUser: UserProfile) => {
    setUnlockingUserId(targetUser.id);
    try {
      await adminApi.unlockUser(targetUser.id, true);
      setPageAlert({
        type: 'success',
        message: `Login lockouts cleared for ${targetUser.email}. Account is ready for sign-in.`,
      });
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to unlock user account.',
      });
    } finally {
      setUnlockingUserId(null);
    }
  };

  const handleConfirmResetPassword = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!resetPwdUser) return;
    setResetPwdError(null);
    const pwdIssue = validateStrongPassword(resetPwdValue);
    if (pwdIssue) {
      setResetPwdError(pwdIssue);
      return;
    }
    setIsResettingPwd(true);
    try {
      await adminApi.resetUserPassword(resetPwdUser.id, resetPwdValue);
      setPageAlert({
        type: 'success',
        message: `Password reset for ${resetPwdUser.email}. Prior sessions were revoked and login lockouts cleared.`,
      });
      setResetPwdUser(null);
      setResetPwdValue('');
      setResetPwdError(null);
      await loadAdminData(true);
    } catch (err: any) {
      setResetPwdError(getApiErrorMessage(err, 'Failed to reset user password.'));
    } finally {
      setIsResettingPwd(false);
    }
  };

  // 1-Click CSV Reports Downloader (Step 9)
  const handleExportCsv = async (type: 'balances' | 'absences' | 'liability' | 'encashment', filename: string) => {
    setIsExportingCsv(type);
    try {
      let blob: Blob;
      if (type === 'balances') {
        blob = await adminApi.exportLeaveBalancesCsv();
      } else if (type === 'absences') {
        blob = await adminApi.exportDepartmentAbsencesCsv();
      } else if (type === 'liability') {
        blob = await adminApi.exportLeaveLiabilityCsv();
      } else {
        blob = await adminApi.exportLeaveEncashmentCsv();
      }
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      window.URL.revokeObjectURL(url);
      document.body.removeChild(a);
      setPageAlert({
        type: 'success',
        message: `${filename} downloaded successfully.`,
      });
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || `Failed to export ${filename}.`,
      });
    } finally {
      setIsExportingCsv(null);
    }
  };

  // Comp-Off Decision Handler (Step 4)
  const handleConfirmCompOffDecision = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!compOffDecision) return;
    if (compOffDecision.action === 'REJECT' && !decisionComments.trim()) {
      setPageAlert({
        type: 'error',
        message: 'A rejection reason is required when rejecting a compensatory off claim.',
      });
      return;
    }
    setIsProcessingDecision(true);
    try {
      if (compOffDecision.action === 'APPROVE') {
        await leaveApi.approveCompOff(compOffDecision.id, decisionComments.trim() || undefined);
      } else {
        await leaveApi.rejectCompOff(compOffDecision.id, decisionComments.trim());
      }
      setPageAlert({
        type: 'success',
        message: `Compensatory off claim successfully ${compOffDecision.action === 'APPROVE' ? 'approved and credited to leave balance' : 'rejected'}.`,
      });
      setCompOffDecision(null);
      setDecisionComments('');
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || `Failed to ${compOffDecision.action.toLowerCase()} compensatory off claim.`,
      });
    } finally {
      setIsProcessingDecision(false);
    }
  };

  // Encashment Decision Handler (Step 8)
  const handleConfirmEncashDecision = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!encashDecision) return;
    if (encashDecision.action === 'REJECT' && !decisionComments.trim()) {
      setPageAlert({
        type: 'error',
        message: 'A rejection reason is required when rejecting a leave encashment request.',
      });
      return;
    }
    setIsProcessingDecision(true);
    try {
      if (encashDecision.action === 'APPROVE') {
        await leaveApi.approveEncashment(encashDecision.id, decisionComments.trim() || undefined);
      } else {
        await leaveApi.rejectEncashment(encashDecision.id, decisionComments.trim());
      }
      setPageAlert({
        type: 'success',
        message: `Leave encashment request successfully ${encashDecision.action === 'APPROVE' ? 'approved and forwarded to payroll' : 'rejected'}.`,
      });
      setEncashDecision(null);
      setDecisionComments('');
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || `Failed to ${encashDecision.action.toLowerCase()} leave encashment request.`,
      });
    } finally {
      setIsProcessingDecision(false);
    }
  };

  const handleManualRefresh = async () => {
    setIsRefreshing(true);
    try {
      await loadAdminData(false);
      setPageAlert({
        type: 'success',
        message: 'Administration telemetry, employee directory, and transactional outbox refreshed.',
      });
    } finally {
      setIsRefreshing(false);
    }
  };

  const handleTriggerSlaCheck = async () => {
    setIsCheckingSla(true);
    try {
      const res = await adminApi.triggerSlaMonitor();
      setLastSla(res);
      setPageAlert({
        type: 'success',
        message: res.message || `SLA breach scan completed: ${res.ticketsChecked ?? 0} tickets inspected, ${res.breachesDetected ?? 0} breach(es) detected.`,
      });
      await loadAdminData(true);
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to trigger SLA breach check.',
      });
    } finally {
      setIsCheckingSla(false);
    }
  };

  useEffect(() => {
    loadAdminData(false);

    // Automatically poll every 10 seconds so newly registered users appear immediately
    const pollInterval = setInterval(() => {
      loadAdminData(true);
    }, 10000);

    // Refresh immediately when HR Admin refocuses or switches to the tab
    const handleFocus = () => {
      loadAdminData(true);
    };
    window.addEventListener('focus', handleFocus);

    return () => {
      clearInterval(pollInterval);
      window.removeEventListener('focus', handleFocus);
    };
  }, [currentPage, statusFilter]);

  const handleTriggerAccrual = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsTriggering(true);
    try {
      const res = await adminApi.triggerAccrual(Number(triggerYear), Number(triggerMonth));
      setLastAccrual(res);
      setIsTriggerModalOpen(false);
      const accrued = res.balancesAccrued ?? res.successCount ?? 0;
      const skipped = res.skippedCount ?? 0;
      const failed = res.failureCount ?? 0;
      setPageAlert({
        type: 'success',
        message: res.message || `Accrual calculation completed: ${accrued} employee balance(s) accrued, ${skipped} skipped (already accrued for ${triggerMonth}/${triggerYear}), ${failed} failed.`,
      });
      await loadAdminData();
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to trigger accrual calculation.',
      });
    } finally {
      setIsTriggering(false);
    }
  };

  const handleTriggerCarryover = () => {
    setConfirmAction({
      isOpen: true,
      title: 'Run Annual Carryover Job',
      message: `Execute annual year-end carryover for ${triggerYear}? This will calculate unused balances and rollover eligible days into ${triggerYear + 1}.`,
      variant: 'primary',
      confirmLabel: 'Run Carryover',
      onConfirm: async () => {
        setIsConfirmLoading(true);
        try {
          const res = await adminApi.triggerYearEndCarryover(Number(triggerYear));
          setLastAccrual(res);
          const carried = res.carriedOverCount ?? res.balancesAccrued ?? res.successCount ?? 0;
          setPageAlert({
            type: 'success',
            message: res.message || `Year-end carryover executed: ${carried} employee balance(s) rolled over into ${triggerYear + 1}.`,
          });
          setIsTriggerModalOpen(false);
          setConfirmAction(null);
          await loadAdminData();
        } catch (err: any) {
          setPageAlert({
            type: 'error',
            message: err.response?.data?.message || 'Failed to trigger year-end carryover.',
          });
        } finally {
          setIsConfirmLoading(false);
        }
      },
    });
  };

  const handleTriggerCarryoverExpiry = () => {
    setConfirmAction({
      isOpen: true,
      title: 'Run Carryover Expiry Job',
      message: `Execute carryover expiry job for ${triggerYear}? Any expired unused carry-over days will be lapsed immediately.`,
      variant: 'warning',
      confirmLabel: 'Run Expiry Job',
      onConfirm: async () => {
        setIsConfirmLoading(true);
        try {
          const res = await adminApi.triggerCarryoverExpiry(Number(triggerYear));
          setLastAccrual(res);
          const expired = res.expiredCount ?? res.balancesAccrued ?? res.successCount ?? 0;
          setPageAlert({
            type: 'success',
            message: res.message || `Carryover expiry executed: ${expired} record(s) evaluated and reset.`,
          });
          setIsTriggerModalOpen(false);
          setConfirmAction(null);
          await loadAdminData();
        } catch (err: any) {
          setPageAlert({
            type: 'error',
            message: err.response?.data?.message || 'Failed to trigger carryover expiry.',
          });
        } finally {
          setIsConfirmLoading(false);
        }
      },
    });
  };

  const handleAssignManager = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!assignForm.employeeId || !assignForm.managerId) {
      setPageAlert({ type: 'error', message: 'Please select both an employee and a manager.' });
      return;
    }
    if (assignForm.employeeId === assignForm.managerId) {
      setPageAlert({ type: 'error', message: 'An employee cannot be assigned as their own manager.' });
      return;
    }

    setIsAssigning(true);
    try {
      await adminApi.assignManager(assignForm.employeeId, assignForm.managerId, 'DIRECT');
      setPageAlert({
        type: 'success',
        message: 'Reporting hierarchy updated: Line manager assigned successfully.',
      });
      setAssignForm({ employeeId: '', managerId: '' });
      await loadAdminData();
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: getApiErrorMessage(err, 'Failed to assign manager.'),
      });
    } finally {
      setIsAssigning(false);
    }
  };

  const handleOpenApproveModal = (user: UserProfile) => {
    setSelectedPendingUser(user);
    setApprovalManagerId('');
    setApprovalQueueIds([]);
    setIsApproveModalOpen(true);
  };

  const handleConfirmApprove = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedPendingUser) return;

    setIsProcessingApproval(true);
    try {
      await adminApi.approveUser(
        selectedPendingUser.id,
        approvalManagerId || undefined,
        undefined,
        approvalQueueIds.length > 0 ? approvalQueueIds : undefined
      );
      setPageAlert({
        type: 'success',
        message: `Employee ${selectedPendingUser.fullName || (selectedPendingUser.firstName + ' ' + selectedPendingUser.lastName)} has been approved and activated! Direct manager hierarchy and leave balances were successfully initialized.`,
      });
      setIsApproveModalOpen(false);
      setSelectedPendingUser(null);
      setApprovalManagerId('');
      setApprovalQueueIds([]);
      await loadAdminData();
    } catch (err: any) {
      setPageAlert({
        type: 'error',
        message: err.response?.data?.message || 'Failed to approve employee registration.',
      });
    } finally {
      setIsProcessingApproval(false);
    }
  };

  const handleRejectRegistration = (user: UserProfile) => {
    setConfirmAction({
      isOpen: true,
      title: 'Reject Employee Registration',
      message: `Are you sure you want to reject registration for ${user.fullName || user.email}? They will not be able to log in to the system.`,
      variant: 'danger',
      confirmLabel: 'Reject Registration',
      onConfirm: async () => {
        setIsConfirmLoading(true);
        try {
          await adminApi.rejectUser(user.id, 'Registration rejected by HR administrator');
          setPageAlert({
            type: 'success',
            message: `Registration for ${user.fullName || user.email} has been rejected.`,
          });
          setConfirmAction(null);
          await loadAdminData();
        } catch (err: any) {
          setPageAlert({
            type: 'error',
            message: err.response?.data?.message || 'Failed to reject employee registration.',
          });
        } finally {
          setIsConfirmLoading(false);
        }
      },
    });
  };

  const safeUsers = Array.isArray(users) ? users : [];
  const activeUsers = safeUsers.filter((u) => u.status === 'ACTIVE');
  const eligibleManagers = activeUsers.filter((u) =>
    Array.isArray(u.roles) && u.roles.some((r) =>
      ['LINE_MANAGER', 'HR_ADMIN', 'ROLE_LINE_MANAGER', 'ROLE_HR_ADMIN', 'MANAGER'].includes(typeof r === 'string' ? r : (r as any)?.name)
    )
  );

  const filteredAdminUsers = safeUsers.filter((u) => {
    const matchesStatus = !adminUserStatusFilter || u.status === adminUserStatusFilter;
    const q = adminUserSearch.toLowerCase().trim();
    const matchesQuery = !q || (
      (u.fullName && u.fullName.toLowerCase().includes(q)) ||
      (u.firstName && u.firstName.toLowerCase().includes(q)) ||
      (u.lastName && u.lastName.toLowerCase().includes(q)) ||
      (u.email && u.email.toLowerCase().includes(q)) ||
      (u.employeeCode && u.employeeCode.toLowerCase().includes(q)) ||
      (u.department?.name && u.department.name.toLowerCase().includes(q)) ||
      (u.jobTitle && u.jobTitle.toLowerCase().includes(q))
    );
    return matchesStatus && matchesQuery;
  });

  const safeAuditLogs = Array.isArray(auditLogs) ? auditLogs : [];
  const filteredAuditLogs = safeAuditLogs.filter((log) => {
    const actorMatch = !auditActorFilter || Boolean(log.actorEmail && log.actorEmail.toLowerCase().includes(auditActorFilter.toLowerCase().trim()));
    const actionMatch = !auditActionFilter || Boolean(log.action && log.action.toLowerCase().includes(auditActionFilter.toLowerCase().trim()));
    return actorMatch && actionMatch;
  });

  return (
    <div className="max-w-7xl mx-auto px-3 sm:px-6 lg:px-8 py-6 sm:py-8 space-y-6 sm:space-y-8 min-w-0">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-950 tracking-tight">
            System Administration
          </h1>
          <p className="text-sm text-slate-600 mt-1">
            Manage people, leave operations, help desk queues, executive reports, and system audit logs.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <button
            type="button"
            onClick={handleManualRefresh}
            disabled={isRefreshing || isLoading}
            className="inline-flex items-center gap-2 px-3.5 py-2 border border-teal-200 text-slate-800 bg-white hover:bg-[#f8fbfb] rounded-lg text-sm font-semibold transition shadow-2xs disabled:opacity-60 cursor-pointer"
          >
            <RefreshCw className={`h-4 w-4 text-[#0e4a5c] ${isRefreshing || isLoading ? 'animate-spin' : ''}`} />
            <span>{isRefreshing ? 'Refreshing...' : 'Refresh'}</span>
          </button>
          <button
            type="button"
            onClick={() => setIsTriggerModalOpen(true)}
            className="px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-sm font-semibold transition shadow-xs cursor-pointer"
          >
            Run Accrual
          </button>
        </div>
      </div>

      {pageAlert && (
        <Alert
          type={pageAlert.type}
          message={pageAlert.message}
          onClose={() => setPageAlert(null)}
        />
      )}

      {/* Admin Section Tabs */}
      <div className="flex flex-wrap items-center gap-2 border-b border-teal-100 pb-3" role="tablist" aria-label="Administration sections">
        <button
          type="button"
          role="tab"
          aria-selected={activeAdminTab === 'PEOPLE'}
          onClick={() => setActiveAdminTab('PEOPLE')}
          className={`inline-flex items-center gap-2 px-3.5 py-2 rounded-xl text-xs font-bold transition cursor-pointer ${
            activeAdminTab === 'PEOPLE'
              ? 'bg-[#0e4a5c] text-white shadow-xs'
              : 'bg-white text-slate-700 border border-teal-200/80 hover:bg-[#f0f9f8]'
          }`}
        >
          <span>People</span>
          {pendingUsers.length > 0 && (
            <span className={`px-2 py-0.5 rounded-full text-xs font-bold ${
              activeAdminTab === 'PEOPLE' ? 'bg-white/20 text-white' : 'bg-amber-100 text-amber-900'
            }`}>
              {pendingUsers.length}
            </span>
          )}
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeAdminTab === 'LEAVE'}
          onClick={() => setActiveAdminTab('LEAVE')}
          className={`inline-flex items-center gap-2 px-3.5 py-2 rounded-xl text-xs font-bold transition cursor-pointer ${
            activeAdminTab === 'LEAVE'
              ? 'bg-[#0e4a5c] text-white shadow-xs'
              : 'bg-white text-slate-700 border border-teal-200/80 hover:bg-[#f0f9f8]'
          }`}
        >
          <span>Leave</span>
          {(pendingCompOffs.length + pendingEncashments.length) > 0 && (
            <span className={`px-2 py-0.5 rounded-full text-xs font-bold ${
              activeAdminTab === 'LEAVE' ? 'bg-white/20 text-white' : 'bg-amber-100 text-amber-900'
            }`}>
              {pendingCompOffs.length + pendingEncashments.length}
            </span>
          )}
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeAdminTab === 'HELPDESK'}
          onClick={() => setActiveAdminTab('HELPDESK')}
          className={`inline-flex items-center gap-2 px-3.5 py-2 rounded-xl text-xs font-bold transition cursor-pointer ${
            activeAdminTab === 'HELPDESK'
              ? 'bg-[#0e4a5c] text-white shadow-xs'
              : 'bg-white text-slate-700 border border-teal-200/80 hover:bg-[#f0f9f8]'
          }`}
        >
          <span>Help desk</span>
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeAdminTab === 'REPORTS'}
          onClick={() => setActiveAdminTab('REPORTS')}
          className={`inline-flex items-center gap-2 px-3.5 py-2 rounded-xl text-xs font-bold transition cursor-pointer ${
            activeAdminTab === 'REPORTS'
              ? 'bg-[#0e4a5c] text-white shadow-xs'
              : 'bg-white text-slate-700 border border-teal-200/80 hover:bg-[#f0f9f8]'
          }`}
        >
          <span>Reports</span>
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeAdminTab === 'SYSTEM'}
          onClick={() => setActiveAdminTab('SYSTEM')}
          className={`inline-flex items-center gap-2 px-3.5 py-2 rounded-xl text-xs font-bold transition cursor-pointer ${
            activeAdminTab === 'SYSTEM'
              ? 'bg-[#0e4a5c] text-white shadow-xs'
              : 'bg-white text-slate-700 border border-teal-200/80 hover:bg-[#f0f9f8]'
          }`}
        >
          <ShieldAlert className="h-3.5 w-3.5" />
          <span>System</span>
          <span className={`px-2 py-0.5 rounded-full text-xs font-bold ${
            activeAdminTab === 'SYSTEM' ? 'bg-white/20 text-white' : 'bg-slate-100 text-slate-700'
          }`}>
            {Array.isArray(auditLogs) ? auditLogs.length : 0}
          </span>
        </button>
      </div>

      {/* PEOPLE TAB: Pending Registrations + Hierarchy Assignment + Employee Directory */}
      {activeAdminTab === 'PEOPLE' && (
        <div className="space-y-6">

      {/* Pending Employee Registrations Card */}
      <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-col sm:flex-row sm:items-center justify-between gap-3 bg-[#fafcfb]">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-bold text-slate-950">Pending Employee Registrations</h2>
              <span className={`text-xs px-2.5 py-0.5 rounded-lg font-semibold border ${
                pendingUsers.length > 0 
                  ? 'bg-amber-50 text-amber-900 border-amber-200' 
                  : 'bg-emerald-50 text-emerald-900 border-emerald-200'
              }`}>
                {pendingUsers.length} awaiting approval
              </span>
            </div>
            <p className="text-xs text-slate-600 mt-0.5">
              Verify identity of newly registered users before granting organizational portal access and leave quotas.
            </p>
          </div>
        </div>

        {isLoading ? (
          <div className="p-6">
            <TableSkeleton rows={3} cols={5} />
          </div>
        ) : pendingUsers.length === 0 ? (
          <div className="py-8 text-center text-sm text-slate-500">
            <p className="font-bold text-[#0d2836]">No Pending Approvals</p>
            <p className="text-xs text-slate-500 mt-0.5">All registered employees are verified and active.</p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-teal-100 text-xs">
              <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
                <tr>
                  <th className="px-4 sm:px-6 py-3 text-left">Employee</th>
                  <th className="px-4 sm:px-6 py-3 text-left">Code</th>
                  <th className="px-4 sm:px-6 py-3 text-left">Department</th>
                  <th className="px-4 sm:px-6 py-3 text-left">Roles</th>
                  <th className="px-4 sm:px-6 py-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-teal-50 bg-white">
                {pendingUsers.map((u) => (
                  <tr key={u.id} className="hover:bg-[#f8fbfb] transition">
                    <td className="px-4 sm:px-6 py-4 whitespace-nowrap">
                      <div className="font-semibold text-slate-950">{u.fullName || `${u.firstName} ${u.lastName}`}</div>
                      <div className="text-slate-500">{u.email}</div>
                    </td>
                    <td className="px-4 sm:px-6 py-4 whitespace-nowrap font-mono text-slate-800 font-medium">
                      {u.employeeCode}
                    </td>
                    <td className="px-4 sm:px-6 py-4 whitespace-nowrap text-slate-700">
                      {u.department?.name || <span className="text-slate-400 italic">None assigned</span>}
                    </td>
                    <td className="px-4 sm:px-6 py-4 whitespace-nowrap">
                      <div className="flex flex-wrap gap-1">
                        {u.roles.map((r) => (
                          <span key={r} className="px-2 py-0.5 rounded-md bg-[#e3f4f1] text-[#0d2836] border border-teal-200/60 font-semibold text-xs">
                            {r}
                          </span>
                        ))}
                      </div>
                    </td>
                    <td className="px-4 sm:px-6 py-4 whitespace-nowrap text-right space-x-2">
                      <button
                        type="button"
                        onClick={() => handleOpenApproveModal(u)}
                        className="px-3 py-1 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-md font-semibold transition text-xs shadow-xs cursor-pointer"
                      >
                        Approve
                      </button>
                      <button
                        type="button"
                        onClick={() => handleRejectRegistration(u)}
                        className="px-3 py-1 bg-white hover:bg-rose-50 text-rose-700 border border-slate-300 hover:border-rose-300 rounded-md font-semibold transition text-xs shadow-2xs cursor-pointer"
                      >
                        Reject
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
        </div>
      )}

      {/* LEAVE TAB: Comp-Off & Encashment + Monthly Accrual Engine */}
      {activeAdminTab === 'LEAVE' && (
        <div className="space-y-6">
      {/* Pending Compensatory Off & Leave Encashment Review (Step 4 & Step 8) */}
      <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-col sm:flex-row sm:items-center justify-between gap-3 bg-[#fafcfb]">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-bold text-slate-950">Compensatory Off &amp; Leave Encashment Claims</h2>
              <div className="flex flex-wrap items-center gap-1.5">
                <span className={`text-xs px-2.5 py-0.5 rounded-lg font-semibold border ${
                  pendingCompOffs.length > 0
                    ? 'bg-amber-50 text-amber-900 border-amber-200'
                    : 'bg-emerald-50 text-emerald-900 border-emerald-200'
                }`}>
                  {pendingCompOffs.length} Comp-Off
                </span>
                <span className={`text-xs px-2.5 py-0.5 rounded-lg font-semibold border ${
                  pendingEncashments.length > 0
                    ? 'bg-amber-50 text-amber-900 border-amber-200'
                    : 'bg-emerald-50 text-emerald-900 border-emerald-200'
                }`}>
                  {pendingEncashments.length} Encashment
                </span>
              </div>
            </div>
            <p className="text-xs text-slate-600 mt-0.5">
              Review and decision overtime comp-off credit claims and employee leave encashment payouts.
            </p>
          </div>
        </div>

        {isLoading ? (
          <div className="p-6">
            <TableSkeleton rows={3} cols={5} />
          </div>
        ) : pendingCompOffs.length === 0 && pendingEncashments.length === 0 ? (
          <div className="py-8 text-center text-sm text-slate-500">
            <p className="font-bold text-[#0d2836]">No Pending Claims</p>
            <p className="text-xs text-slate-500 mt-0.5">All compensatory off claims and encashment requests have been processed.</p>
          </div>
        ) : (
          <div className="p-4 sm:p-6 space-y-6">
            {/* Pending Comp-Off Claims Sub-Table */}
            {pendingCompOffs.length > 0 && (
              <div>
                <h3 className="text-xs font-bold text-[#0d2836] mb-2 flex flex-wrap items-center gap-2">
                  <span className="font-mono text-xs font-bold px-1.5 py-0.5 rounded bg-teal-50 text-[#0e4a5c] border border-teal-200">OVERTIME</span>
                  <span>Pending Compensatory Off Claims ({pendingCompOffs.length})</span>
                </h3>
                <div className="overflow-x-auto border border-teal-100 rounded-xl">
                  <table className="min-w-full divide-y divide-teal-100 text-xs">
                    <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs">
                      <tr>
                        <th className="px-4 py-2.5 text-left">Employee</th>
                        <th className="px-4 py-2.5 text-left">Worked Date</th>
                        <th className="px-4 py-2.5 text-left">Days Earned</th>
                        <th className="px-4 py-2.5 text-left">Duty / Reason</th>
                        <th className="px-4 py-2.5 text-right">Actions</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-teal-50 bg-white">
                      {pendingCompOffs.map((item) => (
                        <tr key={item.id} className="hover:bg-[#f8fbfb]">
                          <td className="px-4 py-3 whitespace-nowrap">
                            <div className="font-semibold text-slate-950">{item.employeeName}</div>
                            <div className="text-slate-500 text-xs">{item.employeeEmail}</div>
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap font-medium text-slate-800">
                            {formatDate(item.workedDate)}
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap font-bold text-[#0e4a5c]">
                            {formatDays(item.daysEarned)}
                          </td>
                          <td className="px-4 py-3 text-slate-600 max-w-xs truncate" title={item.reason}>
                            {item.reason}
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap text-right space-x-2">
                            <button
                              type="button"
                              onClick={() => {
                                setCompOffDecision({
                                  id: item.id,
                                  action: 'APPROVE',
                                  employeeName: item.employeeName,
                                });
                                setDecisionComments('');
                              }}
                              className="px-2.5 py-1 bg-emerald-700 hover:bg-emerald-800 text-white rounded font-bold text-xs transition cursor-pointer shadow-xs"
                            >
                              Approve
                            </button>
                            <button
                              type="button"
                              onClick={() => {
                                setCompOffDecision({
                                  id: item.id,
                                  action: 'REJECT',
                                  employeeName: item.employeeName,
                                });
                                setDecisionComments('');
                              }}
                              className="px-2.5 py-1 bg-white hover:bg-rose-50 text-rose-700 border border-slate-300 rounded font-semibold text-xs transition cursor-pointer"
                            >
                              Reject
                            </button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {/* Pending Encashment Requests Sub-Table */}
            {pendingEncashments.length > 0 && (
              <div>
                <h3 className="text-xs font-bold text-[#0d2836] mb-2 flex flex-wrap items-center gap-2">
                  <span className="font-mono text-xs font-bold px-1.5 py-0.5 rounded bg-teal-50 text-[#0e4a5c] border border-teal-200">PAYROLL</span>
                  <span>Pending Leave Encashment Requests ({pendingEncashments.length})</span>
                </h3>
                <div className="overflow-x-auto border border-teal-100 rounded-xl">
                  <table className="min-w-full divide-y divide-teal-100 text-xs">
                    <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs">
                      <tr>
                        <th className="px-4 py-2.5 text-left">Employee</th>
                        <th className="px-4 py-2.5 text-left">Leave Type</th>
                        <th className="px-4 py-2.5 text-left">Days Requested</th>
                        <th className="px-4 py-2.5 text-left">Year</th>
                        <th className="px-4 py-2.5 text-left">Reason / Notes</th>
                        <th className="px-4 py-2.5 text-right">Actions</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-teal-50 bg-white">
                      {pendingEncashments.map((item) => (
                        <tr key={item.id} className="hover:bg-[#f8fbfb]">
                          <td className="px-4 py-3 whitespace-nowrap">
                            <div className="font-semibold text-slate-950">{item.employeeName}</div>
                            <div className="text-slate-500 text-xs">{item.employeeEmail}</div>
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap font-semibold text-[#0e4a5c]">
                            {item.leaveTypeName}
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap font-bold text-[#0d2836]">
                            {formatDays(item.daysRequested)}
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap text-slate-700">
                            {item.year}
                          </td>
                          <td className="px-4 py-3 text-slate-600 max-w-xs truncate" title={item.reason}>
                            {item.reason}
                          </td>
                          <td className="px-4 py-3 whitespace-nowrap text-right space-x-2">
                            <button
                              type="button"
                              onClick={() => {
                                setEncashDecision({
                                  id: item.id,
                                  action: 'APPROVE',
                                  employeeName: item.employeeName,
                                });
                                setDecisionComments('');
                              }}
                              className="px-2.5 py-1 bg-emerald-700 hover:bg-emerald-800 text-white rounded font-bold text-xs transition cursor-pointer shadow-xs"
                            >
                              Approve
                            </button>
                            <button
                              type="button"
                              onClick={() => {
                                setEncashDecision({
                                  id: item.id,
                                  action: 'REJECT',
                                  employeeName: item.employeeName,
                                });
                                setDecisionComments('');
                              }}
                              className="px-2.5 py-1 bg-white hover:bg-rose-50 text-rose-700 border border-slate-300 rounded font-semibold text-xs transition cursor-pointer"
                            >
                              Reject
                            </button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}
          </div>
        )}
      </div>

      {/* Monthly Accrual Schedule (inside LEAVE tab) */}
      <div className="bg-white rounded-xl border border-teal-100 p-4 sm:p-6 shadow-xs min-w-0">
        <div className="flex flex-wrap items-center justify-between gap-2 pb-3 border-b border-teal-100">
          <h2 className="text-sm font-bold text-slate-950">Monthly Accrual Schedule</h2>
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs px-2.5 py-0.5 rounded-lg bg-emerald-50 text-emerald-800 font-semibold border border-emerald-200">
              Active Schedule (0 0 1 * *)
            </span>
            <button
              type="button"
              onClick={() => setIsTriggerModalOpen(true)}
              className="px-3 py-1 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition shadow-2xs cursor-pointer"
            >
              Run Accrual / Carryover
            </button>
          </div>
        </div>

        <div className="mt-4 space-y-3 text-xs text-slate-600">
          {lastAccrual ? (
            <>
              <div className="flex flex-wrap justify-between items-center gap-2">
                <span>Last Executed Period:</span>
                <span className="font-semibold text-slate-950">
                  Month {lastAccrual.month}, {lastAccrual.year}
                </span>
              </div>
              <div className="flex flex-wrap justify-between items-center gap-2">
                <span>Triggered By:</span>
                <span className="font-mono text-slate-900 font-medium break-all">{lastAccrual.triggeredBy}</span>
              </div>
              <div className="flex flex-wrap justify-between items-center gap-2">
                <span>Run Timestamp:</span>
                <span className="font-medium text-slate-800">
                  {formatDateTime(lastAccrual.runAt || lastAccrual.executedAt || new Date())}
                </span>
              </div>
              <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 pt-2 border-t border-teal-50 text-center">
                <div className="bg-[#fafcfb] border border-teal-100 p-2 rounded-lg">
                  <span className="block text-xs text-slate-500 font-medium">Checked</span>
                  <strong className="text-sm text-slate-950">{lastAccrual.processedCount ?? lastAccrual.usersProcessed ?? 0}</strong>
                </div>
                <div className="bg-emerald-50 border border-emerald-200 p-2 rounded-lg">
                  <span className="block text-xs text-emerald-700 font-medium">Accrued</span>
                  <strong className="text-sm text-emerald-800">{lastAccrual.successCount ?? lastAccrual.balancesAccrued ?? 0}</strong>
                </div>
                <div className="bg-slate-50 border border-slate-200 p-2 rounded-lg">
                  <span className="block text-xs text-slate-600 font-medium">Skipped</span>
                  <strong className="text-sm text-slate-800">{lastAccrual.skippedCount ?? 0}</strong>
                </div>
                <div className="bg-rose-50 border border-rose-200 p-2 rounded-lg">
                  <span className="block text-xs text-rose-700 font-medium">Failed</span>
                  <strong className="text-sm text-rose-800">{lastAccrual.failureCount ?? 0}</strong>
                </div>
              </div>
              {lastAccrual.message && (
                <p className="text-xs text-slate-600 pt-1 italic">{lastAccrual.message}</p>
              )}
            </>
          ) : (
            <div className="py-6 text-center text-slate-400 italic">
              No recorded accrual runs yet. Click &quot;Run Accrual&quot; to execute.
            </div>
          )}
        </div>
      </div>

      {/* Leave Types & Statutory Policies (inside LEAVE tab) */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
          <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-wrap items-center justify-between gap-2 bg-[#fafcfb]">
            <div>
              <h2 className="text-sm font-bold text-slate-950">Leave Types ({leaveTypes.length})</h2>
              <p className="text-xs text-slate-600 mt-0.5">
                Configure attachment, encashment, and parental eligibility rules.
              </p>
            </div>
            <button
              type="button"
              onClick={() => setLeaveTypeModalOpen(true)}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition cursor-pointer"
            >
              <Plus className="h-3.5 w-3.5" />
              <span>New Leave Type</span>
            </button>
          </div>
          {leaveTypes.length === 0 ? (
            <div className="p-6 text-center text-xs text-slate-500">No leave types configured.</div>
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-teal-100 text-xs">
                <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
                  <tr>
                    <th className="px-4 py-2.5 text-left">Type</th>
                    <th className="px-4 py-2.5 text-left">Rules</th>
                    <th className="px-4 py-2.5 text-right">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-teal-50 bg-white">
                  {leaveTypes.map((lt) => (
                    <tr key={lt.id} className="hover:bg-[#f8fbfb]">
                      <td className="px-4 py-3">
                        <div className="font-bold text-slate-950">{lt.name}</div>
                        <div className="font-mono text-xs text-[#0e4a5c]">{lt.code}</div>
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex flex-wrap gap-1">
                          <span className="px-2 py-0.5 rounded bg-slate-100 text-slate-700 font-medium text-xs">
                            {lt.isPaid !== false ? 'Paid' : 'Unpaid'}
                          </span>
                          {lt.requiresAttachment && (
                            <span className="px-2 py-0.5 rounded bg-amber-50 text-amber-800 border border-amber-200 font-medium text-xs">
                              Doc Required
                            </span>
                          )}
                          {lt.isEncashable && (
                            <span className="px-2 py-0.5 rounded bg-emerald-50 text-emerald-800 border border-emerald-200 font-medium text-xs">
                              Encashable
                            </span>
                          )}
                          {lt.eligibleGender && (
                            <span className="px-2 py-0.5 rounded bg-sky-50 text-sky-800 border border-sky-200 font-medium text-xs">
                              {lt.eligibleGender}
                            </span>
                          )}
                        </div>
                      </td>
                      <td className="px-4 py-3 text-right whitespace-nowrap">
                        {lt.isActive !== false ? (
                          <button
                            type="button"
                            onClick={() => handleDeactivateLeaveType(lt)}
                            className="px-2.5 py-1 bg-white hover:bg-rose-50 text-rose-700 border border-slate-300 rounded text-xs font-semibold cursor-pointer"
                          >
                            Deactivate
                          </button>
                        ) : (
                          <span className="text-xs text-slate-400 italic">Inactive</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
          <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-wrap items-center justify-between gap-2 bg-[#fafcfb]">
            <div>
              <h2 className="text-sm font-bold text-slate-950">Leave Policies ({leavePolicies.length})</h2>
              <p className="text-xs text-slate-600 mt-0.5">
                Annual allowances, accrual rates, and carryover caps per type.
              </p>
            </div>
            <button
              type="button"
              onClick={() => {
                setPolicyForm((prev) => ({
                  ...prev,
                  leaveTypeId: leaveTypes[0]?.id || '',
                  policyName: leaveTypes[0] ? `${leaveTypes[0].name} Policy` : 'Leave Policy',
                }));
                setPolicyModalOpen(true);
              }}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition cursor-pointer"
            >
              <Sliders className="h-3.5 w-3.5" />
              <span>Configure Policy</span>
            </button>
          </div>
          {leavePolicies.length === 0 ? (
            <div className="p-6 text-center text-xs text-slate-500">No active policies found.</div>
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-teal-100 text-xs">
                <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
                  <tr>
                    <th className="px-4 py-2.5 text-left">Policy</th>
                    <th className="px-4 py-2.5 text-left">Allowance</th>
                    <th className="px-4 py-2.5 text-left">Carryover</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-teal-50 bg-white">
                  {leavePolicies.map((p) => (
                    <tr key={p.id} className="hover:bg-[#f8fbfb]">
                      <td className="px-4 py-3">
                        <div className="font-bold text-slate-950">{p.policyName}</div>
                        <div className="text-xs text-slate-500">
                          {p.leaveTypeName} ({p.effectiveYear})
                        </div>
                      </td>
                      <td className="px-4 py-3 whitespace-nowrap text-slate-800">
                        <div className="font-semibold">{formatDays(p.annualAllowance)}</div>
                        <div className="text-xs text-slate-500">{p.monthlyAccrualRate}/mo accrual</div>
                      </td>
                      <td className="px-4 py-3 whitespace-nowrap text-slate-700">
                        <div>Max {formatDays(p.maxCarryoverDays)}</div>
                        <div className="text-xs text-slate-500">Expires in {p.carryoverExpiryMonths}m</div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>
        </div>
      )}

      {/* HELP DESK TAB: Helpdesk KPIs, SLA Breach Monitor, Queues & Category Routing */}
      {activeAdminTab === 'HELPDESK' && (
        <div className="space-y-6">
          {executiveSummary && (
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs flex items-center justify-between gap-3">
                <div>
                  <span className="text-xs font-bold text-slate-500 uppercase tracking-wider block">
                    SLA Compliance
                  </span>
                  <span className={`text-2xl font-black mt-0.5 block ${
                    executiveSummary.slaCompliancePercentage >= 90 ? 'text-emerald-700' : 'text-amber-600'
                  }`}>
                    {executiveSummary.slaCompliancePercentage}%
                  </span>
                  <span className="text-xs text-slate-500">
                    {executiveSummary.breachedTickets ?? 0} breach(es) detected
                  </span>
                </div>
                <span className={`text-xs font-mono font-bold px-2.5 py-1 rounded uppercase ${
                  executiveSummary.slaCompliancePercentage >= 90 ? 'bg-emerald-50 text-emerald-800' : 'bg-amber-50 text-amber-800'
                }`}>
                  TARGET &gt;90%
                </span>
              </div>

              <div className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs flex items-center justify-between gap-3">
                <div>
                  <span className="text-xs font-bold text-slate-500 uppercase tracking-wider block">
                    Help Desk CSAT
                  </span>
                  <span className="text-2xl font-black text-amber-600 mt-0.5 flex items-center gap-1">
                    <Star className="h-4 w-4 fill-amber-400 text-amber-500" />
                    {executiveSummary.averageCsatRating ? `${executiveSummary.averageCsatRating} / 5.0` : 'N/A'}
                  </span>
                  <span className="text-xs text-slate-500">
                    {executiveSummary.totalCsatResponses ?? 0} rating(s) submitted
                  </span>
                </div>
                <span className="text-xs font-mono font-bold px-2.5 py-1 rounded bg-amber-50 text-amber-800 uppercase">
                  CSAT
                </span>
              </div>
            </div>
          )}

          {/* SLA Monitor Engine Card */}
          <div className="bg-white rounded-xl border border-teal-100 p-4 sm:p-6 shadow-xs min-w-0">
            <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-teal-100">
              <h2 className="text-sm font-bold text-slate-950">SLA Breach Monitor</h2>
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs px-2.5 py-0.5 rounded-lg bg-[#e3f4f1] text-[#0e4a5c] font-semibold border border-teal-200">
                  Active Poller (0 */5 * * *)
                </span>
                <button
                  type="button"
                  disabled={isCheckingSla}
                  onClick={handleTriggerSlaCheck}
                  className="inline-flex items-center gap-1.5 px-3 py-1 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition disabled:opacity-50 cursor-pointer shadow-2xs"
                >
                  <RefreshCw className={`h-3.5 w-3.5 ${isCheckingSla ? 'animate-spin' : ''}`} />
                  <span>{isCheckingSla ? 'Checking...' : 'Run SLA Check'}</span>
                </button>
              </div>
            </div>

            <div className="mt-4 space-y-3 text-xs text-slate-600">
              {lastSla ? (
                <>
                  <div className="flex flex-wrap justify-between items-center gap-2">
                    <span>Last Inspection Timestamp:</span>
                    <span className="font-semibold text-slate-900">
                      {formatDateTime(lastSla.runAt || lastSla.executedAt || new Date())}
                    </span>
                  </div>
                  <div className="grid grid-cols-1 sm:grid-cols-3 gap-2 pt-3 border-t border-teal-50 text-center">
                    <div className="bg-[#fafcfb] border border-teal-100 p-2.5 rounded-lg">
                      <span className="block text-xs text-slate-500 font-medium">Tickets Checked</span>
                      <strong className="text-sm text-slate-950">{lastSla.ticketsChecked ?? 0}</strong>
                    </div>
                    <div className="bg-amber-50 border border-amber-200 p-2.5 rounded-lg">
                      <span className="block text-xs text-amber-700 font-medium">Breaches Detected</span>
                      <strong className="text-sm text-amber-800">{lastSla.breachesDetected ?? 0}</strong>
                    </div>
                    <div className="bg-rose-50 border border-rose-200 p-2.5 rounded-lg">
                      <span className="block text-xs text-rose-700 font-medium">Events Flagged</span>
                      <strong className="text-sm text-rose-800">{lastSla.breachesFlagged ?? lastSla.breachesDetected ?? 0}</strong>
                    </div>
                  </div>
                  {lastSla.message && (
                    <p className="text-xs text-slate-600 pt-1 italic">{lastSla.message}</p>
                  )}
                </>
              ) : (
                <div className="py-6 text-center text-slate-400 italic">
                  Awaiting first scheduled SLA monitoring cycle. Click &quot;Run SLA Check&quot; to inspect now.
                </div>
              )}
            </div>
          </div>

          {/* Support Queues & Category Routing */}
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
            <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
              <div className="px-4 sm:px-6 py-4 border-b border-teal-100 bg-[#fafcfb] flex flex-wrap items-center justify-between gap-2">
                <div>
                  <h2 className="text-sm font-bold text-slate-950">Support Queues ({queues.length})</h2>
                  <p className="text-xs text-slate-600 mt-0.5">
                    Active specialist queues for help desk routing and agent membership.
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setQueueModalOpen(true)}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold cursor-pointer"
                >
                  <Plus className="h-3.5 w-3.5" />
                  <span>Add Queue</span>
                </button>
              </div>
              {queues.length === 0 ? (
                <div className="p-6 text-center text-xs text-slate-500">No support queues loaded.</div>
              ) : (
                <div className="divide-y divide-teal-50">
                  {queues.map((q) => (
                    <div key={q.id} className="px-4 sm:px-6 py-3 flex flex-wrap items-center justify-between gap-3">
                      <div className="min-w-0">
                        <div className="text-xs font-bold text-slate-950">{q.name}</div>
                        <div className="text-xs text-slate-500 mt-0.5">{q.description || 'General support queue'}</div>
                      </div>
                      <div className="flex items-center gap-2 shrink-0">
                        <span className="font-mono text-xs px-2 py-0.5 rounded bg-[#e3f4f1] text-[#0e4a5c] border border-teal-200 font-semibold">
                          {q.code}
                        </span>
                        <button
                          type="button"
                          onClick={() => handleOpenQueueMembers(q)}
                          className="inline-flex items-center gap-1 px-2.5 py-1 border border-teal-200 bg-white hover:bg-[#f0f9f8] text-slate-800 rounded text-xs font-semibold cursor-pointer"
                        >
                          <Users className="h-3 w-3" />
                          <span>Members</span>
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
              <div className="px-4 sm:px-6 py-4 border-b border-teal-100 bg-[#fafcfb] flex flex-wrap items-center justify-between gap-2">
                <div>
                  <h2 className="text-sm font-bold text-slate-950">Category Routing Rules ({categories.length})</h2>
                  <p className="text-xs text-slate-600 mt-0.5">
                    Default priority and destination queue mapped to each ticket category.
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setCategoryModalOpen(true)}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold cursor-pointer"
                >
                  <Plus className="h-3.5 w-3.5" />
                  <span>Add Category</span>
                </button>
              </div>
              {categories.length === 0 ? (
                <div className="p-6 text-center text-xs text-slate-500">No ticket categories loaded.</div>
              ) : (
                <div className="divide-y divide-teal-50">
                  {categories.map((cat) => (
                    <div key={cat.id} className="px-4 sm:px-6 py-3 flex flex-wrap items-center justify-between gap-2">
                      <div className="min-w-0">
                        <div className="text-xs font-bold text-slate-950">{cat.name}</div>
                        <div className="text-xs text-slate-500">
                          Queue: <span className="font-semibold text-slate-700">{cat.defaultQueueName || 'Tier 1 Support'}</span>
                        </div>
                      </div>
                      <span className="text-xs font-semibold px-2.5 py-0.5 rounded-full bg-slate-100 text-slate-800 border border-slate-200">
                        {cat.defaultPriority}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>

          {/* SLA Policies */}
          <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
            <div className="px-4 sm:px-6 py-4 border-b border-teal-100 bg-[#fafcfb] flex flex-wrap items-center justify-between gap-2">
              <div>
                <h2 className="text-sm font-bold text-slate-950">SLA Policies ({slaPolicies.length})</h2>
                <p className="text-xs text-slate-600 mt-0.5">
                  Business-hour response and resolution targets enforced by ticket priority.
                </p>
              </div>
              <button
                type="button"
                onClick={() => {
                  setEditingSla(null);
                  setSlaForm({ name: '', priority: 'MEDIUM', firstResponseTargetMinutes: '60', resolutionTargetMinutes: '480' });
                  setSlaModalOpen(true);
                }}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold cursor-pointer"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>Add SLA Policy</span>
              </button>
            </div>
            {slaPolicies.length === 0 ? (
              <div className="p-6 text-center text-xs text-slate-500">No SLA policies loaded.</div>
            ) : (
              <div className="overflow-x-auto">
                <table className="min-w-full divide-y divide-teal-100 text-xs">
                  <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
                    <tr>
                      <th className="px-4 sm:px-6 py-3 text-left">Policy Name</th>
                      <th className="px-4 sm:px-6 py-3 text-left">Priority</th>
                      <th className="px-4 sm:px-6 py-3 text-left">First Response</th>
                      <th className="px-4 sm:px-6 py-3 text-left">Resolution Target</th>
                      <th className="px-4 sm:px-6 py-3 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-teal-50 bg-white">
                    {slaPolicies.map((sla) => (
                      <tr key={sla.id} className="hover:bg-[#f8fbfb]">
                        <td className="px-4 sm:px-6 py-3 font-bold text-slate-950">{sla.name}</td>
                        <td className="px-4 sm:px-6 py-3">
                          <span className="px-2.5 py-0.5 rounded-full bg-slate-100 text-slate-800 border border-slate-200 font-semibold text-xs">
                            {sla.priority}
                          </span>
                        </td>
                        <td className="px-4 sm:px-6 py-3 text-slate-700">{sla.firstResponseTargetMinutes} mins</td>
                        <td className="px-4 sm:px-6 py-3 text-slate-700 font-semibold">{sla.resolutionTargetMinutes} mins</td>
                        <td className="px-4 sm:px-6 py-3 text-right">
                          <button
                            type="button"
                            onClick={() => {
                              setEditingSla(sla);
                              setSlaForm({
                                name: sla.name,
                                priority: sla.priority,
                                firstResponseTargetMinutes: String(sla.firstResponseTargetMinutes),
                                resolutionTargetMinutes: String(sla.resolutionTargetMinutes),
                              });
                              setSlaModalOpen(true);
                            }}
                            className="inline-flex items-center gap-1 px-2.5 py-1 border border-teal-200 rounded text-xs font-semibold text-slate-800 bg-white hover:bg-[#f0f9f8] cursor-pointer"
                          >
                            <Pencil className="h-3 w-3" />
                            <span>Edit</span>
                          </button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        </div>
      )}

      {/* REPORTS TAB: Executive Analytics Summary + CSV Data Exports */}
      {activeAdminTab === 'REPORTS' && (
        <div className="space-y-6">
          {executiveSummary && (
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
              <div className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs flex items-center justify-between gap-2">
                <div>
                  <span className="text-xs font-bold text-slate-500 uppercase tracking-wider block">
                    Total Workforce
                  </span>
                  <span className="text-2xl font-black text-[#0d2836] mt-0.5 block">
                    {executiveSummary.totalEmployees}
                  </span>
                  <span className="text-xs text-slate-500">
                    {executiveSummary.activeLeavesToday ?? 0} on leave today
                  </span>
                </div>
                <span className="text-xs font-mono font-bold px-2 py-0.5 rounded bg-slate-100 text-slate-700 uppercase">
                  WORKFORCE
                </span>
              </div>

              <div className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs flex items-center justify-between gap-2">
                <div>
                  <span className="text-xs font-bold text-slate-500 uppercase tracking-wider block">
                    Pending Leave Requests
                  </span>
                  <span className="text-2xl font-black text-[#0e4a5c] mt-0.5 block">
                    {executiveSummary.pendingLeaveRequests ?? 0}
                  </span>
                  <span className="text-xs text-slate-500">
                    {executiveSummary.totalApprovedEncashmentDays ?? 0} encashment day(s) approved
                  </span>
                </div>
                <span className="text-xs font-mono font-bold px-2 py-0.5 rounded bg-teal-50 text-[#0e4a5c] uppercase">
                  LEAVE QUEUE
                </span>
              </div>

              <div className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs flex items-center justify-between gap-2">
                <div>
                  <span className="text-xs font-bold text-slate-500 uppercase tracking-wider block">
                    SLA Compliance
                  </span>
                  <span className={`text-2xl font-black mt-0.5 block ${
                    executiveSummary.slaCompliancePercentage >= 90 ? 'text-emerald-700' : 'text-amber-600'
                  }`}>
                    {executiveSummary.slaCompliancePercentage}%
                  </span>
                  <span className="text-xs text-slate-500">
                    {executiveSummary.breachedTickets ?? 0} breach(es) detected
                  </span>
                </div>
                <span className={`text-xs font-mono font-bold px-2 py-0.5 rounded uppercase ${
                  executiveSummary.slaCompliancePercentage >= 90 ? 'bg-emerald-50 text-emerald-800' : 'bg-amber-50 text-amber-800'
                }`}>
                  TARGET &gt;90%
                </span>
              </div>

              <div className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs flex items-center justify-between gap-2">
                <div>
                  <span className="text-xs font-bold text-slate-500 uppercase tracking-wider block">
                    Help Desk CSAT
                  </span>
                  <span className="text-2xl font-black text-amber-600 mt-0.5 flex items-center gap-1">
                    <Star className="h-4 w-4 fill-amber-400 text-amber-500" />
                    {executiveSummary.averageCsatRating ? `${executiveSummary.averageCsatRating} / 5.0` : 'N/A'}
                  </span>
                  <span className="text-xs text-slate-500">
                    {executiveSummary.totalCsatResponses ?? 0} rating(s) submitted
                  </span>
                </div>
                <span className="text-xs font-mono font-bold px-2 py-0.5 rounded bg-amber-50 text-amber-800 uppercase">
                  CSAT
                </span>
              </div>
            </div>
          )}

          {/* Enterprise HR Analytics & CSV Data Export (Step 9) */}
          <div className="bg-white rounded-xl border border-teal-100 p-4 sm:p-6 shadow-xs min-w-0">
            <div className="pb-4 border-b border-teal-100 flex items-center justify-between">
              <div>
                <div className="flex items-center gap-2">
                  <FileSpreadsheet className="h-5 w-5 text-[#0e4a5c]" />
                  <h2 className="text-sm font-bold text-slate-950">Enterprise HR Analytics &amp; CSV Data Export</h2>
                </div>
                <p className="text-xs text-slate-600 mt-0.5">
                  Instant one-click streaming data export for audits, payroll reconciliation, and departmental workforce analytics.
                </p>
              </div>
            </div>

            <div className="mt-4 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
              <div className="p-4 rounded-xl border border-teal-100 bg-[#fafcfb] flex flex-col justify-between">
                <div>
                  <h3 className="text-xs font-bold text-[#0d2836]">Leave Balances Quota Report</h3>
                  <p className="text-xs text-slate-500 mt-1">
                    Full snapshot of entitled, accrued, used, carried over, and remaining available days across all organization staff.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={isExportingCsv === 'balances'}
                  onClick={() => handleExportCsv('balances', 'leave-balances-report.csv')}
                  className="mt-4 inline-flex items-center justify-center gap-1.5 px-3 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-bold transition shadow-xs disabled:opacity-50 cursor-pointer"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>{isExportingCsv === 'balances' ? 'Exporting...' : 'Export Balances CSV'}</span>
                </button>
              </div>

              <div className="p-4 rounded-xl border border-teal-100 bg-[#fafcfb] flex flex-col justify-between">
                <div>
                  <h3 className="text-xs font-bold text-[#0d2836]">Department Absences Report</h3>
                  <p className="text-xs text-slate-500 mt-1">
                    Absence rates, active leaves, department coverage, and total days taken per organizational business unit.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={isExportingCsv === 'absences'}
                  onClick={() => handleExportCsv('absences', 'department-absences-report.csv')}
                  className="mt-4 inline-flex items-center justify-center gap-1.5 px-3 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-bold transition shadow-xs disabled:opacity-50 cursor-pointer"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>{isExportingCsv === 'absences' ? 'Exporting...' : 'Export Absences CSV'}</span>
                </button>
              </div>

              <div className="p-4 rounded-xl border border-teal-100 bg-[#fafcfb] flex flex-col justify-between">
                <div>
                  <h3 className="text-xs font-bold text-[#0d2836]">Leave Liability &amp; Valuation</h3>
                  <p className="text-xs text-slate-500 mt-1">
                    Unused annual balance liability exposure, carried-forward totals, and encashment balance tracking for finance.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={isExportingCsv === 'liability'}
                  onClick={() => handleExportCsv('liability', 'leave-liability-report.csv')}
                  className="mt-4 inline-flex items-center justify-center gap-1.5 px-3 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-bold transition shadow-xs disabled:opacity-50 cursor-pointer"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>{isExportingCsv === 'liability' ? 'Exporting...' : 'Export Liability CSV'}</span>
                </button>
              </div>

              <div className="p-4 rounded-xl border border-teal-100 bg-[#fafcfb] flex flex-col justify-between">
                <div>
                  <h3 className="text-xs font-bold text-[#0d2836]">Leave Encashment Payouts</h3>
                  <p className="text-xs text-slate-500 mt-1">
                    Approved leave encashments, payout days, and financial audit line-items for payroll accounting.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={isExportingCsv === 'encashment'}
                  onClick={() => handleExportCsv('encashment', 'leave-encashment-payouts.csv')}
                  className="mt-4 inline-flex items-center justify-center gap-1.5 px-3 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-bold transition shadow-xs disabled:opacity-50 cursor-pointer"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>{isExportingCsv === 'encashment' ? 'Exporting...' : 'Export Payroll CSV'}</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* PEOPLE TAB (part 2): Organizational Hierarchy & Staff Directory */}
      {activeAdminTab === 'PEOPLE' && (
        <div className="space-y-6">

      {/* Organizational Hierarchy: Assign Direct Manager */}
      <div ref={hierarchyFormRef} className="bg-white rounded-xl border border-teal-100 p-4 sm:p-6 shadow-xs min-w-0">
        <div className="pb-4 border-b border-teal-100">
          <h2 className="text-sm font-bold text-slate-950">Reporting Hierarchy Assignment</h2>
          <p className="text-xs text-slate-600 mt-0.5">
            Assign or update an employee&apos;s direct line manager for leave approvals.
          </p>
        </div>

        <form onSubmit={handleAssignManager} className="mt-4 grid grid-cols-1 sm:grid-cols-12 gap-4 items-end">
          <div className="sm:col-span-5">
            <label htmlFor="assign-employee-select" className="block text-xs font-semibold text-slate-900 mb-1">
              Select Employee <span className="text-rose-500">*</span>
            </label>
            <select
              id="assign-employee-select"
              required
              value={assignForm.employeeId}
              onChange={(e) => setAssignForm({ ...assignForm, employeeId: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-sm focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
            >
              <option value="">-- Choose Employee --</option>
              {activeUsers.map((u) => (
                <option key={u.id} value={u.id}>
                  {u.firstName} {u.lastName} ({u.email}) - {u.roles.join(', ')}
                </option>
              ))}
            </select>
          </div>

          <div className="sm:col-span-5">
            <label htmlFor="assign-manager-select" className="block text-xs font-semibold text-slate-900 mb-1">
              Select Direct Manager <span className="text-rose-500">*</span>
            </label>
            <select
              id="assign-manager-select"
              ref={managerSelectRef}
              required
              value={assignForm.managerId}
              onChange={(e) => setAssignForm({ ...assignForm, managerId: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-sm focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
            >
              <option value="">-- Choose Manager --</option>
              {eligibleManagers
                .filter((m) => m.id !== assignForm.employeeId)
                .map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.firstName} {m.lastName} ({m.email}) - {m.roles.join(', ')}
                  </option>
                ))}
            </select>
          </div>

          <div className="sm:col-span-2">
            <button
              type="submit"
              disabled={isAssigning}
              className="w-full px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-sm font-semibold disabled:opacity-50 transition shadow-xs cursor-pointer"
            >
              {isAssigning ? 'Saving...' : 'Assign'}
            </button>
          </div>
        </form>
      </div>

      {/* Organization Employees & Staff Directory */}
      <div className="bg-white rounded-xl border border-teal-100 shadow-xs overflow-hidden min-w-0">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-col lg:flex-row lg:items-center justify-between gap-3 bg-[#fafcfb]">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-bold text-slate-950">Organization Employees</h2>
              <span className="text-xs px-2.5 py-0.5 rounded-lg font-semibold border bg-[#e3f4f1] text-[#0d2836] border-teal-200/80">
                {users.length} Total Users
              </span>
            </div>
            <p className="text-xs text-slate-600 mt-0.5">
              Full personnel directory across departments with reporting managers and active permissions.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3">
            {/* Status Filter Buttons */}
            <div className="flex flex-wrap items-center gap-1.5 text-xs">
              {['', 'ACTIVE', 'PENDING_APPROVAL', 'INACTIVE', 'REJECTED'].map((st) => (
                <button
                  key={st}
                  type="button"
                  onClick={() => setAdminUserStatusFilter(st)}
                  className={`px-2.5 py-1 rounded-lg font-semibold transition text-xs cursor-pointer ${
                    adminUserStatusFilter === st
                      ? 'bg-[#0e4a5c] text-white border border-[#0e4a5c] shadow-2xs'
                      : 'bg-white border border-teal-100 text-slate-700 hover:text-black hover:bg-[#f0f9f8]'
                  }`}
                >
                  {st || 'ALL'}
                </button>
              ))}
            </div>

            {/* Search Input */}
            <div className="relative w-full sm:w-56">
              <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
              <input
                type="text"
                aria-label="Search employees by name, code, or department"
                placeholder="Search staff, code, department..."
                value={adminUserSearch}
                onChange={(e) => setAdminUserSearch(e.target.value)}
                className="pl-9 pr-3 py-1.5 border border-teal-200 rounded-lg text-xs focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] w-full bg-white text-slate-950 placeholder:text-slate-400"
              />
            </div>

            <button
              type="button"
              onClick={() => {
                setCreateUserError(null);
                setIsCreateUserOpen(true);
              }}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition shadow-xs cursor-pointer"
            >
              <Plus className="h-3.5 w-3.5" />
              <span>Create Employee</span>
            </button>
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-teal-100 text-xs">
            <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
              <tr>
                <th className="px-4 sm:px-6 py-3 text-left">Employee</th>
                <th className="px-4 sm:px-6 py-3 text-left">Code</th>
                <th className="px-4 sm:px-6 py-3 text-left">Department</th>
                <th className="px-4 sm:px-6 py-3 text-left">Job Title &amp; Roles</th>
                <th className="px-4 sm:px-6 py-3 text-left">Direct Line Manager</th>
                <th className="px-4 sm:px-6 py-3 text-center">Status</th>
                <th className="px-4 sm:px-6 py-3 text-right">Quick Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-teal-50 bg-white">
              {filteredAdminUsers.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-6 py-8 text-center text-slate-400 italic">
                    No employees matching the selected criteria.
                  </td>
                </tr>
              ) : (
                filteredAdminUsers.map((u) => (
                  <tr key={u.id} className="hover:bg-[#f8fbfb] transition">
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap">
                      <div className="font-semibold text-slate-950">{u.fullName || `${u.firstName} ${u.lastName}`}</div>
                      <div className="text-slate-500 text-xs">{u.email}</div>
                    </td>
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap font-mono text-slate-800 font-medium">
                      {u.employeeCode}
                    </td>
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap text-slate-700">
                      {u.department?.name || <span className="text-slate-400 italic">None assigned</span>}
                    </td>
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap">
                      <div className="font-medium text-slate-950">{u.jobTitle || 'Employee'}</div>
                      <div className="flex flex-wrap gap-1 mt-1">
                        {u.roles.map((r) => (
                          <span key={r} className="px-2 py-0.5 rounded bg-[#e3f4f1] text-[#0d2836] border border-teal-200/50 font-semibold text-xs">
                            {r}
                          </span>
                        ))}
                      </div>
                    </td>
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap text-slate-700">
                      {u.manager ? (
                        <span className="font-semibold text-slate-900">
                          {u.manager.fullName}
                        </span>
                      ) : (
                        <span className="inline-flex items-center px-2 py-0.5 rounded text-xs font-semibold bg-amber-50 text-amber-800 border border-amber-200">
                          Unassigned
                        </span>
                      )}
                    </td>
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap text-center">
                      <span
                        className={`px-2.5 py-0.5 rounded-full text-xs font-semibold border ${
                          u.status === 'ACTIVE'
                            ? 'bg-emerald-50 text-emerald-800 border-emerald-200'
                            : u.status === 'PENDING_APPROVAL'
                            ? 'bg-amber-50 text-amber-800 border-amber-200'
                            : 'bg-rose-50 text-rose-800 border-rose-200'
                        }`}
                      >
                        {u.status}
                      </span>
                    </td>
                    <td className="px-4 sm:px-6 py-3.5 whitespace-nowrap text-right">
                      <div className="inline-flex items-center justify-end gap-1.5">
                        {u.status === 'PENDING_APPROVAL' ? (
                          <button
                            type="button"
                            onClick={() => handleOpenApproveModal(u)}
                            className="px-2.5 py-1 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded text-xs font-semibold transition shadow-xs cursor-pointer"
                          >
                            Approve
                          </button>
                        ) : (
                          <>
                            <button
                              type="button"
                              onClick={() => {
                                setAssignForm({
                                  employeeId: u.id,
                                  managerId: u.manager?.id || '',
                                });
                                hierarchyFormRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
                                setTimeout(() => {
                                  managerSelectRef.current?.focus();
                                }, 350);
                              }}
                              className="px-2.5 py-1 bg-white hover:bg-[#f0f9f8] text-slate-800 rounded text-xs font-semibold border border-teal-200 transition shadow-2xs cursor-pointer"
                            >
                              Set Manager
                            </button>
                            <button
                              type="button"
                              disabled={unlockingUserId === u.id}
                              onClick={() => handleUnlockUser(u)}
                              title="Clear rate-limit lockouts and ensure account is active"
                              className="px-2.5 py-1 bg-white hover:bg-emerald-50 text-emerald-800 rounded text-xs font-semibold border border-emerald-200 transition shadow-2xs disabled:opacity-50 cursor-pointer"
                            >
                              {unlockingUserId === u.id ? 'Unlocking...' : 'Unlock'}
                            </button>
                            <button
                              type="button"
                              onClick={() => {
                                setResetPwdUser(u);
                                setResetPwdValue('');
                              }}
                              title="Reset password and revoke prior refresh tokens"
                              className="px-2.5 py-1 bg-white hover:bg-amber-50 text-amber-800 rounded text-xs font-semibold border border-amber-200 transition shadow-2xs cursor-pointer"
                            >
                              Reset Pwd
                            </button>
                            <button
                              type="button"
                              onClick={() => openEditUserModal(u)}
                              title="Edit employee role, department, or profile"
                              className="px-2.5 py-1 bg-white hover:bg-[#f0f9f8] text-slate-800 rounded text-xs font-semibold border border-teal-200 transition shadow-2xs cursor-pointer"
                            >
                              Edit
                            </button>
                            <button
                              type="button"
                              onClick={() => handleOpenBalancesModal(u)}
                              title="Adjust employee leave balances"
                              className="px-2.5 py-1 bg-white hover:bg-[#f0f9f8] text-[#0e4a5c] rounded text-xs font-semibold border border-teal-200 transition shadow-2xs cursor-pointer"
                            >
                              Balances
                            </button>
                            {u.status === 'ACTIVE' && u.id !== currentUser?.id && (
                              <button
                                type="button"
                                onClick={() => handleDeactivateUser(u)}
                                title="Deactivate leaver and revoke sessions"
                                className="inline-flex items-center gap-1 px-2.5 py-1 bg-white hover:bg-rose-50 text-rose-700 rounded text-xs font-semibold border border-rose-200 transition shadow-2xs cursor-pointer"
                              >
                                <UserX className="h-3 w-3" />
                                <span>Deactivate</span>
                              </button>
                            )}
                          </>
                        )}
                      </div>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Organizational Departments Directory (inside PEOPLE tab) */}
      <div className="bg-white rounded-xl border border-teal-100 shadow-xs overflow-hidden min-w-0">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-wrap items-center justify-between gap-2 bg-[#fafcfb]">
          <div>
            <h2 className="text-sm font-bold text-slate-950">Departments ({departments.length})</h2>
            <p className="text-xs text-slate-600 mt-0.5">
              Create and maintain business units for employee assignment and leave overlap tracking.
            </p>
          </div>
          <button
            type="button"
            onClick={() => {
              setEditingDept(null);
              setDeptForm({ name: '', code: '' });
              setDeptModalOpen(true);
            }}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition cursor-pointer"
          >
            <Plus className="h-3.5 w-3.5" />
            <span>Add Department</span>
          </button>
        </div>

        {departments.length === 0 ? (
          <div className="p-6 text-center text-xs text-slate-500">No departments configured.</div>
        ) : (
          <div className="divide-y divide-teal-50">
            {departments.map((d) => (
              <div key={d.id} className="px-4 sm:px-6 py-3 flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-3 min-w-0">
                  <span className="font-mono text-xs px-2 py-0.5 rounded bg-[#e3f4f1] text-[#0e4a5c] border border-teal-200 font-bold">
                    {d.code}
                  </span>
                  <span className="text-xs font-bold text-slate-950">{d.name}</span>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    setEditingDept(d);
                    setDeptForm({ name: d.name, code: d.code });
                    setDeptModalOpen(true);
                  }}
                  className="inline-flex items-center gap-1 px-2.5 py-1 border border-teal-200 rounded text-xs font-semibold text-slate-800 bg-white hover:bg-[#f0f9f8] cursor-pointer"
                >
                  <Pencil className="h-3 w-3" />
                  <span>Edit</span>
                </button>
              </div>
            ))}
          </div>
        )}
      </div>
        </div>
      )}

      {/* SYSTEM TAB: Transactional Event Outbox + Audit Trail */}
      {activeAdminTab === 'SYSTEM' && (
        <div className="space-y-6">
      {/* Transactional Event Outbox Inspector */}
      <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs min-w-0">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-100 flex flex-col sm:flex-row sm:items-center justify-between gap-3 bg-[#fafcfb]">
          <h2 className="text-sm font-bold text-slate-950">Transactional Event Outbox</h2>

          {/* Outbox Status Filter */}
          <div className="flex flex-wrap items-center gap-1.5 text-xs">
            {['', 'PENDING', 'PROCESSED', 'FAILED'].map((st) => (
              <button
                key={st}
                type="button"
                onClick={() => {
                  setStatusFilter(st);
                  setCurrentPage(0);
                }}
                className={`px-2.5 py-1 rounded-lg font-semibold transition cursor-pointer ${
                  statusFilter === st
                    ? 'bg-[#0e4a5c] text-white border border-[#0e4a5c] shadow-2xs'
                    : 'bg-white border border-teal-100 text-slate-700 hover:text-black hover:bg-[#f0f9f8]'
                }`}
              >
                {st || 'ALL'}
              </button>
            ))}
          </div>
        </div>

        {isLoading ? (
          <div className="p-6">
            <TableSkeleton rows={4} cols={6} />
          </div>
        ) : !outboxPage || outboxPage.content.length === 0 ? (
          <div className="p-12 text-center text-slate-500 text-sm">
            No events found in outbox matching filter.
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-teal-100 text-xs">
              <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
                <tr>
                  <th className="px-4 sm:px-6 py-3 text-left">Event Type</th>
                  <th className="px-4 sm:px-6 py-3 text-left">Aggregate</th>
                  <th className="px-4 sm:px-6 py-3 text-center">Status</th>
                  <th className="px-4 sm:px-6 py-3 text-center">Retries</th>
                  <th className="px-4 sm:px-6 py-3 text-left">Created At</th>
                  <th className="px-4 sm:px-6 py-3 text-right">Payload</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-teal-50 bg-white">
                {outboxPage.content.map((ev) => (
                  <tr key={ev.id} className="hover:bg-[#f8fbfb] transition">
                    <td className="px-4 sm:px-6 py-3 font-mono font-semibold text-[#0d2836]">
                      {ev.eventType}
                    </td>
                    <td className="px-4 sm:px-6 py-3 text-slate-600 font-mono">
                      {ev.aggregateType || ev.sourceDomain} &bull; {(ev.aggregateId || ev.id)?.slice(0, 8)}...
                    </td>
                    <td className="px-4 sm:px-6 py-3 text-center">
                      <span
                        className={`inline-flex px-2 py-0.5 rounded-full text-xs font-bold ${
                          ev.status === 'PROCESSED' || ev.status === 'PUBLISHED'
                            ? 'bg-emerald-50 text-emerald-800 border border-emerald-200'
                            : ev.status === 'FAILED'
                            ? 'bg-rose-50 text-rose-800 border border-rose-200'
                            : 'bg-amber-50 text-amber-800 border border-amber-200'
                        }`}
                      >
                        {ev.status}
                      </span>
                    </td>
                    <td className="px-4 sm:px-6 py-3 text-center font-medium text-slate-800">
                      {ev.retryCount ?? ev.retryAttempts ?? 0}
                    </td>
                    <td className="px-4 sm:px-6 py-3 text-slate-500 whitespace-nowrap">
                      {formatDateTime(ev.createdAt)}
                    </td>
                    <td className="px-4 sm:px-6 py-3 text-right">
                      <button
                        type="button"
                        onClick={() => setSelectedEvent(ev)}
                        className="text-xs text-[#0e4a5c] hover:text-black font-semibold transition cursor-pointer"
                      >
                        View
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {/* Pagination Controls */}
        {outboxPage && outboxPage.totalPages > 1 && (
          <div className="px-4 sm:px-6 py-3 border-t border-teal-100 flex flex-wrap items-center justify-between gap-2 text-xs text-slate-600 bg-[#fafcfb]">
            <span>
              Page {outboxPage.number + 1} of {outboxPage.totalPages} ({outboxPage.totalElements} total entries)
            </span>
            <div className="flex gap-2">
              <button
                type="button"
                disabled={outboxPage.number === 0}
                onClick={() => setCurrentPage((p) => Math.max(0, p - 1))}
                className="px-3 py-1 border border-teal-200 rounded-lg bg-white disabled:opacity-40 hover:bg-[#f8fbfb] font-medium text-slate-800 transition cursor-pointer"
              >
                Previous
              </button>
              <button
                type="button"
                disabled={outboxPage.number + 1 >= outboxPage.totalPages}
                onClick={() => setCurrentPage((p) => p + 1)}
                className="px-3 py-1 border border-teal-200 rounded-lg bg-white disabled:opacity-40 hover:bg-[#f8fbfb] font-medium text-slate-800 transition cursor-pointer"
              >
                Next
              </button>
            </div>
          </div>
        )}
      </div>

      {/* System Audit Trail & Compliance Logs */}
      <div className="bg-white rounded-xl border border-teal-100 overflow-hidden shadow-xs space-y-4 p-4 sm:p-6 min-w-0">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 border-b border-teal-100 pb-4">
          <div>
            <div className="flex items-center gap-2">
              <ShieldAlert className="h-5 w-5 text-[#0e4a5c]" />
              <h2 className="text-base font-bold text-slate-950">System Audit Trail &amp; Compliance Logs</h2>
            </div>
            <p className="text-xs text-slate-600 mt-0.5">
              Immutable chronological log of all critical HR, leave encashment, and ITSM actions with actor identity and IP address traceability.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2 w-full sm:w-auto">
            <input
              type="text"
              aria-label="Filter audit logs by actor email"
              value={auditActorFilter}
              onChange={(e) => setAuditActorFilter(e.target.value)}
              placeholder="Filter by actor email..."
              className="w-full sm:w-auto px-3 py-1.5 border border-teal-200 rounded-lg text-xs bg-white text-slate-800 focus:outline-none focus:border-[#0e4a5c]"
            />
            <input
              type="text"
              aria-label="Filter audit logs by action"
              value={auditActionFilter}
              onChange={(e) => setAuditActionFilter(e.target.value)}
              placeholder="Filter by action (e.g., LEAVE_APPROVED)..."
              className="w-full sm:w-auto px-3 py-1.5 border border-teal-200 rounded-lg text-xs bg-white text-slate-800 focus:outline-none focus:border-[#0e4a5c]"
            />
          </div>
        </div>

        {filteredAuditLogs.length === 0 ? (
          <div className="py-12 text-center text-slate-500 text-xs">
            No audit log entries found matching criteria.
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-teal-100 text-xs">
              <thead className="bg-[#f8fbfb] text-slate-700 font-semibold uppercase tracking-wider text-xs border-b border-teal-100">
                <tr>
                  <th className="px-4 py-3 text-left">Timestamp</th>
                  <th className="px-4 py-3 text-left">Actor</th>
                  <th className="px-4 py-3 text-left">Action</th>
                  <th className="px-4 py-3 text-left">Entity</th>
                  <th className="px-4 py-3 text-left">Details</th>
                  <th className="px-4 py-3 text-right">Client IP</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-teal-50 bg-white">
                {filteredAuditLogs.map((log) => (
                  <tr key={log.id} className="hover:bg-[#f8fbfb] transition">
                    <td className="px-4 py-3 whitespace-nowrap text-slate-500 font-mono text-xs">
                      {formatDateTime(log.timestamp)}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap font-medium text-slate-900">
                      {log.actorEmail}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      <span className="px-2 py-0.5 rounded text-xs font-bold bg-[#e3f4f1] text-[#0e4a5c] border border-teal-200">
                        {log.action}
                      </span>
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap text-slate-600 font-mono text-xs">
                      {log.entityType} ({log.entityId ? log.entityId.slice(0, 8) : 'N/A'})
                    </td>
                    <td className="px-4 py-3 text-slate-700 max-w-xs truncate" title={log.details}>
                      {log.details || '—'}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap text-right font-mono text-slate-500 text-xs">
                      {log.ipAddress || '127.0.0.1'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
        </div>
      )}

      {/* Trigger Accrual Modal */}
      <Modal
        isOpen={isTriggerModalOpen}
        onClose={() => setIsTriggerModalOpen(false)}
        title="Trigger Monthly Leave Accrual"
        maxWidth="md"
      >
        <form onSubmit={handleTriggerAccrual} className="space-y-4">
          <p className="text-xs text-slate-600">
            Manually executing the accrual engine calculates active policy allocations for all eligible employees and generates balance transactions.
          </p>

          <div className="grid grid-cols-2 gap-4">
            <div>
              <label htmlFor="trigger-year-input" className="block text-xs font-semibold text-slate-900 mb-1">
                Year
              </label>
              <input
                id="trigger-year-input"
                type="number"
                required
                value={triggerYear}
                onChange={(e) => setTriggerYear(Number(e.target.value))}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-sm focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="trigger-month-input" className="block text-xs font-semibold text-slate-900 mb-1">
                Month (1-12)
              </label>
              <input
                id="trigger-month-input"
                type="number"
                min={1}
                max={12}
                required
                value={triggerMonth}
                onChange={(e) => setTriggerMonth(Number(e.target.value))}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-sm focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
              />
            </div>
          </div>

          <div className="pt-4 border-t border-teal-100 flex flex-wrap items-center justify-between gap-2">
            <div className="flex gap-2">
              <button
                type="button"
                disabled={isTriggering}
                onClick={handleTriggerCarryover}
                className="px-3 py-1.5 border border-teal-200 bg-[#e3f4f1] text-[#0d2836] hover:bg-teal-100 rounded-lg text-xs font-semibold disabled:opacity-50 transition"
              >
                Year-End Carryover
              </button>
              <button
                type="button"
                disabled={isTriggering}
                onClick={handleTriggerCarryoverExpiry}
                className="px-3 py-1.5 border border-amber-200 bg-amber-50 text-amber-900 hover:bg-amber-100 rounded-lg text-xs font-semibold disabled:opacity-50 transition"
              >
                Expire Carryover
              </button>
            </div>

            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => setIsTriggerModalOpen(false)}
                className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-[#f8fbfb] transition"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isTriggering}
                className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 transition shadow-xs"
              >
                {isTriggering ? 'Running...' : 'Run Accrual'}
              </button>
            </div>
          </div>
        </form>
      </Modal>

      {/* Payload Modal */}
      {selectedEvent && (
        <Modal
          isOpen={!!selectedEvent}
          onClose={() => setSelectedEvent(null)}
          title={`Event Payload: ${selectedEvent.eventType}`}
          maxWidth="lg"
        >
          <div className="space-y-4 text-xs">
            <div className="grid grid-cols-2 gap-2 bg-[#fafcfb] border border-teal-100 p-3 rounded-xl text-slate-800">
              <div>Aggregate Type: <strong>{selectedEvent.aggregateType || selectedEvent.sourceDomain}</strong></div>
              <div>Aggregate ID: <strong className="font-mono">{selectedEvent.aggregateId || selectedEvent.id}</strong></div>
              <div>Status: <strong>{selectedEvent.status}</strong></div>
              <div>Retry Count: <strong>{selectedEvent.retryCount ?? selectedEvent.retryAttempts ?? 0}</strong></div>
            </div>

            <div>
              <span className="font-semibold text-slate-900 block mb-1">Payload JSON:</span>
              <pre className="bg-slate-950 text-slate-100 p-3.5 rounded-xl overflow-x-auto text-xs font-mono whitespace-pre-wrap border border-slate-800">
                {(() => {
                  try {
                    return JSON.stringify(JSON.parse(selectedEvent.payload), null, 2);
                  } catch {
                    return selectedEvent.payload;
                  }
                })()}
              </pre>
            </div>

            {selectedEvent.lastError && (
              <div className="bg-rose-50 border border-rose-200 text-rose-800 p-3 rounded-xl">
                <span className="font-semibold block mb-0.5">Last Delivery Error:</span>
                <p>{selectedEvent.lastError}</p>
              </div>
            )}

            <div className="pt-2 border-t border-teal-100 flex justify-end">
              <button
                type="button"
                onClick={() => setSelectedEvent(null)}
                className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition cursor-pointer"
              >
                Close
              </button>
            </div>
          </div>
        </Modal>
      )}

      {/* Approve Employee Modal */}
      {isApproveModalOpen && selectedPendingUser && (
        <Modal
          isOpen={isApproveModalOpen}
          onClose={() => {
            if (!isProcessingApproval) {
              setIsApproveModalOpen(false);
              setSelectedPendingUser(null);
            }
          }}
          title="Approve Employee Registration"
          maxWidth="md"
        >
          <form onSubmit={handleConfirmApprove} className="space-y-4">
            <div className="bg-[#fafcfb] p-4 rounded-xl border border-teal-100 text-xs space-y-2">
              <div className="flex justify-between">
                <span className="text-slate-500">Applicant:</span>
                <span className="font-semibold text-slate-950">{selectedPendingUser.fullName || `${selectedPendingUser.firstName} ${selectedPendingUser.lastName}`}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-slate-500">Email:</span>
                <span className="font-mono text-slate-800 font-medium">{selectedPendingUser.email}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-slate-500">Employee Code:</span>
                <span className="font-mono text-slate-800 font-medium">{selectedPendingUser.employeeCode}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-slate-500">Department:</span>
                <span className="text-slate-800">{selectedPendingUser.department?.name || 'None'}</span>
              </div>
            </div>

            <div className="bg-[#e3f4f1] border border-teal-200 text-[#0d2836] p-3.5 rounded-xl text-xs">
              <p className="font-semibold mb-1">What happens upon approval?</p>
              <ul className="list-disc list-inside space-y-0.5 text-[#0e4a5c]">
                <li>Account status changes from <strong>PENDING_APPROVAL</strong> to <strong>ACTIVE</strong>.</li>
                <li>Employee can immediately log in to the portal.</li>
                <li>Current-year leave balances are automatically allocated for all active leave types.</li>
                <li>Direct reporting line manager hierarchy is established.</li>
              </ul>
            </div>

            <div>
              <label htmlFor="approve-manager-select" className="block text-xs font-semibold text-slate-900 mb-1">
                Assign Direct Line Manager (Optional, Recommended)
              </label>
              <select
                id="approve-manager-select"
                value={approvalManagerId}
                onChange={(e) => setApprovalManagerId(e.target.value)}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-sm focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
              >
                <option value="">-- Assign Manager Later --</option>
                {eligibleManagers.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.firstName} {m.lastName} ({m.email}) - {m.roles.join(', ')}
                  </option>
                ))}
              </select>
              <p className="text-xs text-slate-500 mt-1">
                Assigning a line manager now ensures the employee can submit leave requests immediately without routing delays.
              </p>
            </div>

            {selectedPendingUser.roles.some((r) => r.includes('SUPPORT_AGENT')) && queues.length > 0 && (
              <div>
                <span className="block text-xs font-semibold text-slate-900 mb-1.5">
                  Assign Support Queues (Support Agent)
                </span>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 border border-teal-100 rounded-xl p-3 bg-[#fafcfb]">
                  {queues.map((q) => {
                    const checked = approvalQueueIds.includes(q.id);
                    return (
                      <label
                        key={q.id}
                        htmlFor={`approve-queue-${q.id}`}
                        className="flex items-center gap-2 text-xs text-slate-800 cursor-pointer"
                      >
                        <input
                          id={`approve-queue-${q.id}`}
                          type="checkbox"
                          checked={checked}
                          onChange={(e) => {
                            if (e.target.checked) {
                              setApprovalQueueIds((prev) => [...prev, q.id]);
                            } else {
                              setApprovalQueueIds((prev) => prev.filter((id) => id !== q.id));
                            }
                          }}
                          className="h-4 w-4 rounded border-teal-300 text-[#0e4a5c] focus:ring-[#0e4a5c]"
                        />
                        <span className="font-medium">{q.name}</span>
                      </label>
                    );
                  })}
                </div>
                <p className="text-xs text-slate-500 mt-1">
                  If left unchecked, the agent defaults to Tier 1 Support upon activation.
                </p>
              </div>
            )}

            <div className="pt-4 border-t border-teal-100 flex items-center justify-end gap-3">
              <button
                type="button"
                disabled={isProcessingApproval}
                onClick={() => {
                  setIsApproveModalOpen(false);
                  setSelectedPendingUser(null);
                }}
                className="px-4 py-2 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-[#f8fbfb] disabled:opacity-50 transition"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isProcessingApproval}
                className="px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 transition shadow-xs"
              >
                {isProcessingApproval ? 'Activating Employee...' : 'Approve & Activate'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {/* Comp-Off Decision Modal */}
      {compOffDecision && (
        <Modal
          isOpen={Boolean(compOffDecision)}
          onClose={() => {
            if (!isProcessingDecision) setCompOffDecision(null);
          }}
          title={`${compOffDecision.action === 'APPROVE' ? 'Approve' : 'Reject'} Compensatory Off Claim`}
          maxWidth="sm"
        >
          <form onSubmit={handleConfirmCompOffDecision} className="space-y-4">
            <p className="text-xs text-slate-600">
              Are you sure you want to {compOffDecision.action.toLowerCase()} the compensatory off claim for <strong>{compOffDecision.employeeName}</strong>?
              {compOffDecision.action === 'APPROVE' && ' The earned working days will be immediately credited to their leave quota.'}
            </p>

            <div>
              <label htmlFor="compoff-decision-comments" className="block text-xs font-semibold text-slate-900 mb-1">
                {compOffDecision.action === 'REJECT' ? (
                  <>Rejection Reason <span className="text-rose-500">*</span></>
                ) : (
                  'Review Comments (Optional)'
                )}
              </label>
              <textarea
                id="compoff-decision-comments"
                rows={2}
                required={compOffDecision.action === 'REJECT'}
                value={decisionComments}
                onChange={(e) => setDecisionComments(e.target.value)}
                placeholder={compOffDecision.action === 'REJECT' ? 'Provide a clear rejection reason...' : 'Add decision notes or rationale...'}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
              />
            </div>

            <div className="pt-3 border-t border-teal-100 flex items-center justify-end gap-2">
              <button
                type="button"
                disabled={isProcessingDecision}
                onClick={() => setCompOffDecision(null)}
                className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isProcessingDecision}
                className={`px-4 py-1.5 text-white rounded-lg text-xs font-bold transition shadow-xs cursor-pointer ${
                  compOffDecision.action === 'APPROVE' ? 'bg-emerald-700 hover:bg-emerald-800' : 'bg-rose-700 hover:bg-rose-800'
                }`}
              >
                {isProcessingDecision ? 'Saving...' : `Confirm ${compOffDecision.action}`}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {/* Leave Encashment Decision Modal */}
      {encashDecision && (
        <Modal
          isOpen={Boolean(encashDecision)}
          onClose={() => {
            if (!isProcessingDecision) setEncashDecision(null);
          }}
          title={`${encashDecision.action === 'APPROVE' ? 'Approve' : 'Reject'} Leave Encashment`}
          maxWidth="sm"
        >
          <form onSubmit={handleConfirmEncashDecision} className="space-y-4">
            <p className="text-xs text-slate-600">
              Are you sure you want to {encashDecision.action.toLowerCase()} the leave encashment request for <strong>{encashDecision.employeeName}</strong>?
              {encashDecision.action === 'APPROVE' && ' The encashed days will be deducted from their leave balance and recorded for payroll processing.'}
            </p>

            <div>
              <label htmlFor="encash-decision-comments" className="block text-xs font-semibold text-slate-900 mb-1">
                {encashDecision.action === 'REJECT' ? (
                  <>Rejection Reason <span className="text-rose-500">*</span></>
                ) : (
                  'Review Comments (Optional)'
                )}
              </label>
              <textarea
                id="encash-decision-comments"
                rows={2}
                required={encashDecision.action === 'REJECT'}
                value={decisionComments}
                onChange={(e) => setDecisionComments(e.target.value)}
                placeholder={encashDecision.action === 'REJECT' ? 'Provide a clear rejection reason...' : 'Add payroll reference or approval comments...'}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
              />
            </div>

            <div className="pt-3 border-t border-teal-100 flex items-center justify-end gap-2">
              <button
                type="button"
                disabled={isProcessingDecision}
                onClick={() => setEncashDecision(null)}
                className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isProcessingDecision}
                className={`px-4 py-1.5 text-white rounded-lg text-xs font-bold transition shadow-xs cursor-pointer ${
                  encashDecision.action === 'APPROVE' ? 'bg-emerald-700 hover:bg-emerald-800' : 'bg-rose-700 hover:bg-rose-800'
                }`}
              >
                {isProcessingDecision ? 'Saving...' : `Confirm ${encashDecision.action}`}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {/* Admin Password Reset Modal */}
      {resetPwdUser && (
        <Modal
          isOpen={Boolean(resetPwdUser)}
          onClose={() => {
            if (!isResettingPwd) {
              setResetPwdUser(null);
              setResetPwdValue('');
              setResetPwdError(null);
            }
          }}
          title="Reset Employee Password"
          maxWidth="sm"
        >
          <form onSubmit={handleConfirmResetPassword} className="space-y-4">
            {resetPwdError && (
              <Alert type="error" message={resetPwdError} onClose={() => setResetPwdError(null)} />
            )}
            <p className="text-xs text-slate-600">
              Set a new temporary password for <strong>{resetPwdUser.fullName || resetPwdUser.email}</strong> ({resetPwdUser.email}).
              All active refresh tokens for this user will be revoked and any login rate-limit lockouts will be cleared.
            </p>

            <div>
              <label htmlFor="reset-password-input" className="block text-xs font-semibold text-slate-900 mb-1">
                Temporary Password <span className="text-rose-500">*</span>
              </label>
              <input
                id="reset-password-input"
                type="password"
                required
                minLength={8}
                maxLength={72}
                autoComplete="new-password"
                value={resetPwdValue}
                onChange={(e) => {
                  setResetPwdValue(e.target.value);
                  if (resetPwdError) setResetPwdError(null);
                }}
                placeholder="Min 8 chars: upper, lower, digit, symbol"
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs focus:ring-1 focus:ring-[#0e4a5c] focus:border-[#0e4a5c] bg-white text-slate-950"
              />
            </div>

            <div className="pt-3 border-t border-teal-100 flex items-center justify-end gap-2">
              <button
                type="button"
                disabled={isResettingPwd}
                onClick={() => {
                  setResetPwdUser(null);
                  setResetPwdValue('');
                  setResetPwdError(null);
                }}
                className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isResettingPwd || resetPwdValue.length < 8}
                className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-bold transition shadow-xs disabled:opacity-50 cursor-pointer"
              >
                {isResettingPwd ? 'Resetting...' : 'Reset Password'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {/* Create Employee Modal */}
      <Modal
        isOpen={isCreateUserOpen}
        onClose={() => {
          if (!isCreatingUser) {
            setIsCreateUserOpen(false);
            setCreateUserError(null);
          }
        }}
        title="Create Employee Account"
        maxWidth="lg"
      >
        <form onSubmit={handleCreateUserSubmit} className="space-y-4">
          {createUserError && (
            <Alert type="error" message={createUserError} onClose={() => setCreateUserError(null)} />
          )}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="create-first-name" className="block text-xs font-semibold text-slate-900 mb-1">
                First Name <span className="text-rose-500">*</span>
              </label>
              <input
                id="create-first-name"
                type="text"
                required
                value={createUserForm.firstName}
                onChange={(e) => {
                  setCreateUserForm({ ...createUserForm, firstName: e.target.value });
                  if (createUserError) setCreateUserError(null);
                }}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="create-last-name" className="block text-xs font-semibold text-slate-900 mb-1">
                Last Name <span className="text-rose-500">*</span>
              </label>
              <input
                id="create-last-name"
                type="text"
                required
                value={createUserForm.lastName}
                onChange={(e) => {
                  setCreateUserForm({ ...createUserForm, lastName: e.target.value });
                  if (createUserError) setCreateUserError(null);
                }}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="create-email" className="block text-xs font-semibold text-slate-900 mb-1">
                Work Email <span className="text-rose-500">*</span>
              </label>
              <input
                id="create-email"
                type="email"
                required
                value={createUserForm.email}
                onChange={(e) => {
                  setCreateUserForm({ ...createUserForm, email: e.target.value });
                  if (createUserError) setCreateUserError(null);
                }}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="create-password" className="block text-xs font-semibold text-slate-900 mb-1">
                Initial Password <span className="text-rose-500">*</span>
              </label>
              <div className="relative">
                <input
                  id="create-password"
                  type={showCreatePassword ? 'text' : 'password'}
                  required
                  minLength={8}
                  maxLength={72}
                  autoComplete="new-password"
                  value={createUserForm.password}
                  onChange={(e) => {
                    setCreateUserForm({ ...createUserForm, password: e.target.value });
                    if (createUserError) setCreateUserError(null);
                  }}
                  placeholder="e.g. Staff@2026!"
                  className="block w-full px-3 pr-9 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                />
                <button
                  type="button"
                  onClick={() => setShowCreatePassword(!showCreatePassword)}
                  aria-label={showCreatePassword ? 'Hide initial password' : 'Show initial password'}
                  className="absolute inset-y-0 right-0 pr-2.5 flex items-center text-slate-400 hover:text-slate-600 cursor-pointer"
                >
                  {showCreatePassword ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                </button>
              </div>
              <p className="mt-1 text-xs text-slate-500">
                Requires 8+ chars with uppercase, lowercase, number, and symbol (no spaces).
              </p>
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <div>
              <label htmlFor="create-role" className="block text-xs font-semibold text-slate-900 mb-1">
                Role <span className="text-rose-500">*</span>
              </label>
              <select
                id="create-role"
                value={createUserForm.roleName}
                onChange={(e) => setCreateUserForm({ ...createUserForm, roleName: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="EMPLOYEE">Employee</option>
                <option value="LINE_MANAGER">Line Manager</option>
                <option value="SUPPORT_AGENT">Support Agent</option>
                <option value="HR_ADMIN">HR Admin</option>
              </select>
            </div>
            <div>
              <label htmlFor="create-department" className="block text-xs font-semibold text-slate-900 mb-1">
                Department
              </label>
              <select
                id="create-department"
                value={createUserForm.departmentId}
                onChange={(e) => setCreateUserForm({ ...createUserForm, departmentId: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="">-- Unassigned --</option>
                {departments.map((d) => (
                  <option key={d.id} value={d.id}>{d.name}</option>
                ))}
              </select>
            </div>
            <div>
              <label htmlFor="create-gender" className="block text-xs font-semibold text-slate-900 mb-1">
                Leave Eligibility Profile
              </label>
              <select
                id="create-gender"
                value={createUserForm.gender}
                onChange={(e) => setCreateUserForm({ ...createUserForm, gender: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="">Unspecified</option>
                <option value="FEMALE">Female (Maternity)</option>
                <option value="MALE">Male (Paternity)</option>
                <option value="OTHER">Other</option>
              </select>
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="create-job-title" className="block text-xs font-semibold text-slate-900 mb-1">
                Job Title
              </label>
              <input
                id="create-job-title"
                type="text"
                value={createUserForm.jobTitle}
                onChange={(e) => setCreateUserForm({ ...createUserForm, jobTitle: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="create-manager" className="block text-xs font-semibold text-slate-900 mb-1">
                Direct Manager (Optional)
              </label>
              <select
                id="create-manager"
                value={createUserForm.managerId}
                onChange={(e) => setCreateUserForm({ ...createUserForm, managerId: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="">-- None --</option>
                {eligibleManagers.map((m) => (
                  <option key={m.id} value={m.id}>{m.firstName} {m.lastName} ({m.email})</option>
                ))}
              </select>
            </div>
          </div>

          {createUserForm.roleName === 'SUPPORT_AGENT' && queues.length > 0 && (
            <div>
              <span className="block text-xs font-semibold text-slate-900 mb-1">Support Queues</span>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 border border-teal-100 rounded-xl p-3 bg-[#fafcfb]">
                {queues.map((q) => {
                  const checked = createUserForm.queueIds.includes(q.id);
                  return (
                    <label key={q.id} htmlFor={`create-queue-${q.id}`} className="flex items-center gap-2 text-xs text-slate-800 cursor-pointer">
                      <input
                        id={`create-queue-${q.id}`}
                        type="checkbox"
                        checked={checked}
                        onChange={(e) => {
                          setCreateUserForm((prev) => ({
                            ...prev,
                            queueIds: e.target.checked
                              ? [...prev.queueIds, q.id]
                              : prev.queueIds.filter((id) => id !== q.id),
                          }));
                        }}
                        className="h-4 w-4 rounded border-teal-300 text-[#0e4a5c]"
                      />
                      <span>{q.name}</span>
                    </label>
                  );
                })}
              </div>
            </div>
          )}

          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              disabled={isCreatingUser}
              onClick={() => {
                setIsCreateUserOpen(false);
                setCreateUserError(null);
              }}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isCreatingUser}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isCreatingUser ? 'Creating...' : 'Create Employee'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Edit Employee Modal */}
      {editingUser && (
        <Modal
          isOpen={Boolean(editingUser)}
          onClose={() => !isSavingUserEdit && setEditingUser(null)}
          title={`Edit Employee: ${editingUser.fullName || editingUser.email}`}
          maxWidth="md"
        >
          <form onSubmit={handleSaveUserEdit} className="space-y-4">
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label htmlFor="edit-first-name" className="block text-xs font-semibold text-slate-900 mb-1">
                  First Name <span className="text-rose-500">*</span>
                </label>
                <input
                  id="edit-first-name"
                  type="text"
                  required
                  value={editUserForm.firstName}
                  onChange={(e) => setEditUserForm({ ...editUserForm, firstName: e.target.value })}
                  className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                />
              </div>
              <div>
                <label htmlFor="edit-last-name" className="block text-xs font-semibold text-slate-900 mb-1">
                  Last Name <span className="text-rose-500">*</span>
                </label>
                <input
                  id="edit-last-name"
                  type="text"
                  required
                  value={editUserForm.lastName}
                  onChange={(e) => setEditUserForm({ ...editUserForm, lastName: e.target.value })}
                  className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                />
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label htmlFor="edit-role" className="block text-xs font-semibold text-slate-900 mb-1">
                  Primary Role
                </label>
                <select
                  id="edit-role"
                  value={editUserForm.roleName}
                  onChange={(e) => setEditUserForm({ ...editUserForm, roleName: e.target.value })}
                  className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                >
                  <option value="EMPLOYEE">Employee</option>
                  <option value="LINE_MANAGER">Line Manager</option>
                  <option value="SUPPORT_AGENT">Support Agent</option>
                  <option value="HR_ADMIN">HR Admin</option>
                </select>
              </div>
              <div>
                <label htmlFor="edit-department" className="block text-xs font-semibold text-slate-900 mb-1">
                  Department
                </label>
                <select
                  id="edit-department"
                  value={editUserForm.departmentId}
                  onChange={(e) => setEditUserForm({ ...editUserForm, departmentId: e.target.value })}
                  className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                >
                  <option value="">-- Unassigned --</option>
                  {departments.map((d) => (
                    <option key={d.id} value={d.id}>{d.name}</option>
                  ))}
                </select>
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label htmlFor="edit-job-title" className="block text-xs font-semibold text-slate-900 mb-1">
                  Job Title
                </label>
                <input
                  id="edit-job-title"
                  type="text"
                  value={editUserForm.jobTitle}
                  onChange={(e) => setEditUserForm({ ...editUserForm, jobTitle: e.target.value })}
                  className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                />
              </div>
              <div>
                <label htmlFor="edit-gender" className="block text-xs font-semibold text-slate-900 mb-1">
                  Leave Eligibility Profile
                </label>
                <select
                  id="edit-gender"
                  value={editUserForm.gender}
                  onChange={(e) => setEditUserForm({ ...editUserForm, gender: e.target.value })}
                  className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                >
                  <option value="">Unspecified</option>
                  <option value="FEMALE">Female (Maternity)</option>
                  <option value="MALE">Male (Paternity)</option>
                  <option value="OTHER">Other</option>
                </select>
              </div>
            </div>

            <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
              <button
                type="button"
                disabled={isSavingUserEdit}
                onClick={() => setEditingUser(null)}
                className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isSavingUserEdit}
                className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
              >
                {isSavingUserEdit ? 'Saving...' : 'Save Changes'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {/* Adjust Leave Balances Modal */}
      {balanceTargetUser && (
        <Modal
          isOpen={Boolean(balanceTargetUser)}
          onClose={() => !isAdjustingBalance && setBalanceTargetUser(null)}
          title={`Adjust Balances: ${balanceTargetUser.fullName || balanceTargetUser.email}`}
          maxWidth="md"
        >
          <div className="space-y-4">
            {isLoadingBalances ? (
              <p className="text-xs text-slate-500 py-4">Loading employee balances...</p>
            ) : userBalances.length === 0 ? (
              <p className="text-xs text-slate-500 py-4">No leave balances initialized for this user.</p>
            ) : (
              <>
                <div className="divide-y divide-teal-50 border border-teal-100 rounded-xl bg-[#fafcfb] text-xs">
                  {userBalances.map((b) => (
                    <div key={b.id} className="px-3 py-2 flex items-center justify-between gap-2">
                      <span className="font-semibold text-slate-900">{b.leaveTypeName}</span>
                      <span className="font-mono text-[#0e4a5c] font-bold">
                        {formatDays(b.availableDays)} available ({b.usedDays} used)
                      </span>
                    </div>
                  ))}
                </div>

                <form onSubmit={handleSubmitAdjustBalance} className="space-y-3 pt-2 border-t border-teal-100">
                  <div>
                    <label htmlFor="adjust-balance-select" className="block text-xs font-semibold text-slate-900 mb-1">
                      Leave Balance <span className="text-rose-500">*</span>
                    </label>
                    <select
                      id="adjust-balance-select"
                      required
                      value={adjustForm.balanceId}
                      onChange={(e) => setAdjustForm({ ...adjustForm, balanceId: e.target.value })}
                      className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                    >
                      {userBalances.map((b) => (
                        <option key={b.id} value={b.id}>
                          {b.leaveTypeName} ({b.year}) — {formatDays(b.availableDays)} available
                        </option>
                      ))}
                    </select>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                    <div>
                      <label htmlFor="adjust-tx-type" className="block text-xs font-semibold text-slate-900 mb-1">
                        Adjustment Type <span className="text-rose-500">*</span>
                      </label>
                      <select
                        id="adjust-tx-type"
                        value={adjustForm.transactionType}
                        onChange={(e) => setAdjustForm({ ...adjustForm, transactionType: e.target.value as any })}
                        className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                      >
                        <option value="MANUAL_ADJUSTMENT">Credit / Adjustment (+)</option>
                        <option value="DEDUCTION">Deduction (-)</option>
                        <option value="REVERSAL">Reversal (Refund Used)</option>
                        <option value="CARRYOVER_RESET">Set Carryover Days</option>
                      </select>
                    </div>
                    <div>
                      <label htmlFor="adjust-days" className="block text-xs font-semibold text-slate-900 mb-1">
                        Days <span className="text-rose-500">*</span>
                      </label>
                      <input
                        id="adjust-days"
                        type="number"
                        step="0.5"
                        required
                        value={adjustForm.amountDays}
                        onChange={(e) => setAdjustForm({ ...adjustForm, amountDays: e.target.value })}
                        className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                      />
                    </div>
                  </div>

                  <div>
                    <label htmlFor="adjust-reason" className="block text-xs font-semibold text-slate-900 mb-1">
                      Audit Reason <span className="text-rose-500">*</span>
                    </label>
                    <input
                      id="adjust-reason"
                      type="text"
                      required
                      value={adjustForm.description}
                      onChange={(e) => setAdjustForm({ ...adjustForm, description: e.target.value })}
                      placeholder="e.g., Onboarding balance grant or reconciliation"
                      className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
                    />
                  </div>

                  <div className="pt-2 flex justify-end gap-2">
                    <button
                      type="button"
                      onClick={() => setBalanceTargetUser(null)}
                      className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
                    >
                      Close
                    </button>
                    <button
                      type="submit"
                      disabled={isAdjustingBalance}
                      className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
                    >
                      {isAdjustingBalance ? 'Applying...' : 'Apply Adjustment'}
                    </button>
                  </div>
                </form>
              </>
            )}
          </div>
        </Modal>
      )}

      {/* Department Add/Edit Modal */}
      <Modal
        isOpen={deptModalOpen}
        onClose={() => !isSavingDept && setDeptModalOpen(false)}
        title={editingDept ? 'Edit Department' : 'Add Department'}
        maxWidth="sm"
      >
        <form onSubmit={handleSaveDepartment} className="space-y-4">
          <div>
            <label htmlFor="dept-name-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Department Name <span className="text-rose-500">*</span>
            </label>
            <input
              id="dept-name-input"
              type="text"
              required
              value={deptForm.name}
              onChange={(e) => setDeptForm({ ...deptForm, name: e.target.value })}
              placeholder="e.g., Finance & Payroll"
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>
          <div>
            <label htmlFor="dept-code-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Code <span className="text-rose-500">*</span>
            </label>
            <input
              id="dept-code-input"
              type="text"
              required
              maxLength={20}
              value={deptForm.code}
              onChange={(e) => setDeptForm({ ...deptForm, code: e.target.value.toUpperCase() })}
              placeholder="e.g., FIN"
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs font-mono bg-white text-slate-950"
            />
          </div>
          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setDeptModalOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSavingDept}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSavingDept ? 'Saving...' : 'Save Department'}
            </button>
          </div>
        </form>
      </Modal>

      {/* New Leave Type Modal */}
      <Modal
        isOpen={leaveTypeModalOpen}
        onClose={() => !isSavingLeaveType && setLeaveTypeModalOpen(false)}
        title="New Leave Type"
        maxWidth="md"
      >
        <form onSubmit={handleCreateLeaveTypeSubmit} className="space-y-4">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="lt-name" className="block text-xs font-semibold text-slate-900 mb-1">
                Name <span className="text-rose-500">*</span>
              </label>
              <input
                id="lt-name"
                type="text"
                required
                value={leaveTypeForm.name}
                onChange={(e) => setLeaveTypeForm({ ...leaveTypeForm, name: e.target.value })}
                placeholder="e.g., Study Leave"
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="lt-code" className="block text-xs font-semibold text-slate-900 mb-1">
                Code <span className="text-rose-500">*</span>
              </label>
              <input
                id="lt-code"
                type="text"
                required
                maxLength={20}
                value={leaveTypeForm.code}
                onChange={(e) => setLeaveTypeForm({ ...leaveTypeForm, code: e.target.value.toUpperCase() })}
                placeholder="e.g., STUDY"
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs font-mono bg-white text-slate-950"
              />
            </div>
          </div>

          <div>
            <label htmlFor="lt-gender" className="block text-xs font-semibold text-slate-900 mb-1">
              Gender Eligibility Restriction
            </label>
            <select
              id="lt-gender"
              value={leaveTypeForm.eligibleGender}
              onChange={(e) => setLeaveTypeForm({ ...leaveTypeForm, eligibleGender: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            >
              <option value="">All Employees</option>
              <option value="FEMALE">Female Only</option>
              <option value="MALE">Male Only</option>
            </select>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2 text-xs text-slate-800">
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={leaveTypeForm.isPaid}
                onChange={(e) => setLeaveTypeForm({ ...leaveTypeForm, isPaid: e.target.checked })}
                className="h-4 w-4 rounded border-teal-300 text-[#0e4a5c]"
              />
              <span>Paid Leave</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={leaveTypeForm.requiresAttachment}
                onChange={(e) => setLeaveTypeForm({ ...leaveTypeForm, requiresAttachment: e.target.checked })}
                className="h-4 w-4 rounded border-teal-300 text-[#0e4a5c]"
              />
              <span>Doc Required</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={leaveTypeForm.isEncashable}
                onChange={(e) => setLeaveTypeForm({ ...leaveTypeForm, isEncashable: e.target.checked })}
                className="h-4 w-4 rounded border-teal-300 text-[#0e4a5c]"
              />
              <span>Encashable</span>
            </label>
          </div>

          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setLeaveTypeModalOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSavingLeaveType}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSavingLeaveType ? 'Creating...' : 'Create Leave Type'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Configure Leave Policy Modal */}
      <Modal
        isOpen={policyModalOpen}
        onClose={() => !isSavingPolicy && setPolicyModalOpen(false)}
        title="Configure Leave Policy"
        maxWidth="md"
      >
        <form onSubmit={handleSavePolicySubmit} className="space-y-4">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="pol-type" className="block text-xs font-semibold text-slate-900 mb-1">
                Leave Type <span className="text-rose-500">*</span>
              </label>
              <select
                id="pol-type"
                required
                value={policyForm.leaveTypeId}
                onChange={(e) => setPolicyForm({ ...policyForm, leaveTypeId: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                {leaveTypes.map((lt) => (
                  <option key={lt.id} value={lt.id}>{lt.name} ({lt.code})</option>
                ))}
              </select>
            </div>
            <div>
              <label htmlFor="pol-year" className="block text-xs font-semibold text-slate-900 mb-1">
                Effective Year <span className="text-rose-500">*</span>
              </label>
              <input
                id="pol-year"
                type="number"
                required
                value={policyForm.effectiveYear}
                onChange={(e) => setPolicyForm({ ...policyForm, effectiveYear: Number(e.target.value) })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
          </div>

          <div>
            <label htmlFor="pol-name" className="block text-xs font-semibold text-slate-900 mb-1">
              Policy Name <span className="text-rose-500">*</span>
            </label>
            <input
              id="pol-name"
              type="text"
              required
              value={policyForm.policyName}
              onChange={(e) => setPolicyForm({ ...policyForm, policyName: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="pol-allowance" className="block text-xs font-semibold text-slate-900 mb-1">
                Annual Allowance (Days)
              </label>
              <input
                id="pol-allowance"
                type="number"
                step="0.5"
                min="0"
                required
                value={policyForm.annualAllowance}
                onChange={(e) => setPolicyForm({ ...policyForm, annualAllowance: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="pol-accrual" className="block text-xs font-semibold text-slate-900 mb-1">
                Monthly Accrual Rate
              </label>
              <input
                id="pol-accrual"
                type="number"
                step="0.25"
                min="0"
                required
                value={policyForm.monthlyAccrualRate}
                onChange={(e) => setPolicyForm({ ...policyForm, monthlyAccrualRate: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="pol-carryover" className="block text-xs font-semibold text-slate-900 mb-1">
                Max Carryover Days
              </label>
              <input
                id="pol-carryover"
                type="number"
                step="0.5"
                min="0"
                required
                value={policyForm.maxCarryoverDays}
                onChange={(e) => setPolicyForm({ ...policyForm, maxCarryoverDays: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="pol-expiry" className="block text-xs font-semibold text-slate-900 mb-1">
                Carryover Expiry (Months)
              </label>
              <input
                id="pol-expiry"
                type="number"
                min="0"
                required
                value={policyForm.carryoverExpiryMonths}
                onChange={(e) => setPolicyForm({ ...policyForm, carryoverExpiryMonths: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
          </div>

          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setPolicyModalOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSavingPolicy}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSavingPolicy ? 'Saving...' : 'Save Policy'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Create Support Queue Modal */}
      <Modal
        isOpen={queueModalOpen}
        onClose={() => !isSavingQueue && setQueueModalOpen(false)}
        title="Add Support Queue"
        maxWidth="sm"
      >
        <form onSubmit={handleCreateQueueSubmit} className="space-y-4">
          <div>
            <label htmlFor="queue-name-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Queue Name <span className="text-rose-500">*</span>
            </label>
            <input
              id="queue-name-input"
              type="text"
              required
              value={queueForm.name}
              onChange={(e) => setQueueForm({ ...queueForm, name: e.target.value })}
              placeholder="e.g., Security & Access"
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>
          <div>
            <label htmlFor="queue-desc-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Description
            </label>
            <input
              id="queue-desc-input"
              type="text"
              value={queueForm.description}
              onChange={(e) => setQueueForm({ ...queueForm, description: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>
          <div>
            <label htmlFor="queue-email-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Email Alias (Optional)
            </label>
            <input
              id="queue-email-input"
              type="email"
              value={queueForm.emailAlias}
              onChange={(e) => setQueueForm({ ...queueForm, emailAlias: e.target.value })}
              placeholder="support-queue@company.com"
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>
          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setQueueModalOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSavingQueue}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSavingQueue ? 'Creating...' : 'Create Queue'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Queue Members Modal */}
      {membersModalQueue && (
        <Modal
          isOpen={Boolean(membersModalQueue)}
          onClose={() => setMembersModalQueue(null)}
          title={`Queue Members: ${membersModalQueue.name}`}
          maxWidth="md"
        >
          <div className="space-y-4">
            <form onSubmit={handleAddQueueMember} className="flex flex-wrap gap-2">
              <select
                aria-label="Select support agent to add"
                required
                value={memberAddUserId}
                onChange={(e) => setMemberAddUserId(e.target.value)}
                className="flex-1 px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="">-- Select Agent to Add --</option>
                {safeUsers
                  .filter((u) => u.status === 'ACTIVE' && u.roles.some((r) => r.includes('SUPPORT_AGENT') || r.includes('HR_ADMIN')))
                  .map((u) => (
                    <option key={u.id} value={u.id}>
                      {u.fullName || u.email} ({u.roles.join(', ')})
                    </option>
                  ))}
              </select>
              <button
                type="submit"
                className="px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold cursor-pointer"
              >
                Add Agent
              </button>
            </form>

            {isLoadingMembers ? (
              <p className="text-xs text-slate-500 py-4">Loading queue members...</p>
            ) : queueMembers.length === 0 ? (
              <p className="text-xs text-slate-500 py-4">No active agents assigned to this queue yet.</p>
            ) : (
              <div className="divide-y divide-teal-50 border border-teal-100 rounded-xl bg-[#fafcfb]">
                {queueMembers.map((m) => (
                  <div key={m.agentUserId} className="px-4 py-2.5 flex items-center justify-between gap-2 text-xs">
                    <div>
                      <div className="font-bold text-slate-950">{m.agentName}</div>
                      <div className="text-slate-500">{m.agentEmail}</div>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleRemoveQueueMember(m.agentUserId)}
                      className="px-2.5 py-1 border border-rose-200 bg-white hover:bg-rose-50 text-rose-700 rounded text-xs font-semibold cursor-pointer"
                    >
                      Remove
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        </Modal>
      )}

      {/* Create Ticket Category Modal */}
      <Modal
        isOpen={categoryModalOpen}
        onClose={() => !isSavingCategory && setCategoryModalOpen(false)}
        title="Add Ticket Category"
        maxWidth="md"
      >
        <form onSubmit={handleCreateCategorySubmit} className="space-y-4">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="cat-name-input" className="block text-xs font-semibold text-slate-900 mb-1">
                Category Name <span className="text-rose-500">*</span>
              </label>
              <input
                id="cat-name-input"
                type="text"
                required
                value={categoryForm.name}
                onChange={(e) => setCategoryForm({ ...categoryForm, name: e.target.value })}
                placeholder="e.g., Facilities & Access"
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="cat-code-input" className="block text-xs font-semibold text-slate-900 mb-1">
                Code <span className="text-rose-500">*</span>
              </label>
              <input
                id="cat-code-input"
                type="text"
                required
                maxLength={30}
                value={categoryForm.code}
                onChange={(e) => setCategoryForm({ ...categoryForm, code: e.target.value.toUpperCase() })}
                placeholder="FACILITIES"
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs font-mono bg-white text-slate-950"
              />
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="cat-priority-select" className="block text-xs font-semibold text-slate-900 mb-1">
                Default Priority
              </label>
              <select
                id="cat-priority-select"
                value={categoryForm.defaultPriority}
                onChange={(e) => setCategoryForm({ ...categoryForm, defaultPriority: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="LOW">Low</option>
                <option value="MEDIUM">Medium</option>
                <option value="HIGH">High</option>
                <option value="URGENT">Urgent</option>
              </select>
            </div>
            <div>
              <label htmlFor="cat-queue-select" className="block text-xs font-semibold text-slate-900 mb-1">
                Default Destination Queue
              </label>
              <select
                id="cat-queue-select"
                value={categoryForm.defaultQueueId}
                onChange={(e) => setCategoryForm({ ...categoryForm, defaultQueueId: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="">Tier 1 Support (Default)</option>
                {queues.map((q) => (
                  <option key={q.id} value={q.id}>{q.name}</option>
                ))}
              </select>
            </div>
          </div>

          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setCategoryModalOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSavingCategory}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSavingCategory ? 'Creating...' : 'Create Category'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Add / Edit SLA Policy Modal */}
      <Modal
        isOpen={slaModalOpen}
        onClose={() => !isSavingSla && setSlaModalOpen(false)}
        title={editingSla ? `Edit SLA Policy (${editingSla.priority})` : 'Add SLA Policy'}
        maxWidth="sm"
      >
        <form onSubmit={handleSaveSlaSubmit} className="space-y-4">
          <div>
            <label htmlFor="sla-name-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Policy Name <span className="text-rose-500">*</span>
            </label>
            <input
              id="sla-name-input"
              type="text"
              required
              value={slaForm.name}
              onChange={(e) => setSlaForm({ ...slaForm, name: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>

          {!editingSla && (
            <div>
              <label htmlFor="sla-priority-select" className="block text-xs font-semibold text-slate-900 mb-1">
                Priority <span className="text-rose-500">*</span>
              </label>
              <select
                id="sla-priority-select"
                value={slaForm.priority}
                onChange={(e) => setSlaForm({ ...slaForm, priority: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="LOW">Low</option>
                <option value="MEDIUM">Medium</option>
                <option value="HIGH">High</option>
                <option value="URGENT">Urgent</option>
              </select>
            </div>
          )}

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="sla-first-response" className="block text-xs font-semibold text-slate-900 mb-1">
                First Response (min)
              </label>
              <input
                id="sla-first-response"
                type="number"
                min="1"
                required
                value={slaForm.firstResponseTargetMinutes}
                onChange={(e) => setSlaForm({ ...slaForm, firstResponseTargetMinutes: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
            <div>
              <label htmlFor="sla-resolution" className="block text-xs font-semibold text-slate-900 mb-1">
                Resolution Target (min)
              </label>
              <input
                id="sla-resolution"
                type="number"
                min="2"
                required
                value={slaForm.resolutionTargetMinutes}
                onChange={(e) => setSlaForm({ ...slaForm, resolutionTargetMinutes: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
          </div>

          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setSlaModalOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSavingSla}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSavingSla ? 'Saving...' : 'Save Policy'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Enterprise Confirmation Dialog */}
      {confirmAction && (
        <ConfirmModal
          isOpen={confirmAction.isOpen}
          onClose={() => setConfirmAction(null)}
          onConfirm={confirmAction.onConfirm}
          title={confirmAction.title}
          message={confirmAction.message}
          variant={confirmAction.variant}
          confirmLabel={confirmAction.confirmLabel}
          cancelLabel="Cancel"
          isLoading={isConfirmLoading}
        />
      )}
    </div>
  );
};
