import { apiClient } from './client';
import {
  ApiResponse,
  LeaveBalance,
  LeavePolicy,
  LeaveRequest,
  LeaveType,
  SubmitLeaveRequestDto,
  DepartmentOverlapItem,
  CompOffRequest,
  SubmitCompOffRequestDto,
  LeaveEncashmentRequest,
  SubmitEncashmentRequestDto,
  TeamCapacityDay,
} from '../types';

export const leaveApi = {
  getLeaveTypes: async (): Promise<LeaveType[]> => {
    const res = await apiClient.get<ApiResponse<LeaveType[]>>('/api/leave/types');
    return res.data.data;
  },

  getMyBalances: async (year?: number): Promise<LeaveBalance[]> => {
    const url = year ? `/api/leave/balances/me?year=${year}` : '/api/leave/balances/me';
    const res = await apiClient.get<ApiResponse<LeaveBalance[]>>(url);
    return res.data.data;
  },

  getUserBalances: async (userId: string, year?: number): Promise<LeaveBalance[]> => {
    const url = year ? `/api/leave/balances/user/${userId}?year=${year}` : `/api/leave/balances/user/${userId}`;
    const res = await apiClient.get<ApiResponse<LeaveBalance[]>>(url);
    return res.data.data;
  },

  getMyRequests: async (): Promise<LeaveRequest[]> => {
    const res = await apiClient.get<ApiResponse<LeaveRequest[]>>('/api/leave/requests/my-requests');
    return res.data.data;
  },

  getAllRequests: async (): Promise<LeaveRequest[]> => {
    const res = await apiClient.get<ApiResponse<LeaveRequest[]>>('/api/leave/requests/all');
    return res.data.data;
  },

  getRequestById: async (id: string): Promise<LeaveRequest> => {
    const res = await apiClient.get<ApiResponse<LeaveRequest>>(`/api/leave/requests/${id}`);
    return res.data.data;
  },

  submitRequest: async (payload: SubmitLeaveRequestDto): Promise<LeaveRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveRequest>>('/api/leave/requests', payload);
    return res.data.data;
  },

  getPendingApprovals: async (): Promise<LeaveRequest[]> => {
    const res = await apiClient.get<ApiResponse<LeaveRequest[]>>('/api/leave/requests/pending-approvals');
    return res.data.data;
  },

  approveRequest: async (id: string, comments?: string): Promise<LeaveRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveRequest>>(`/api/leave/requests/${id}/approve`, { comments });
    return res.data.data;
  },

  rejectRequest: async (id: string, comments?: string): Promise<LeaveRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveRequest>>(`/api/leave/requests/${id}/reject`, { comments });
    return res.data.data;
  },

  cancelRequest: async (id: string): Promise<LeaveRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveRequest>>(`/api/leave/requests/${id}/cancel`);
    return res.data.data;
  },

  // 1. Leave Attachment Upload
  uploadAttachment: async (file: File): Promise<string> => {
    const formData = new FormData();
    formData.append('file', file);
    const res = await apiClient.post<ApiResponse<{ attachmentUrl: string }>>('/api/leave/requests/upload-attachment', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    });
    return res.data.data.attachmentUrl;
  },

  downloadAttachment: async (attachmentUrl: string): Promise<void> => {
    const response = await apiClient.get(attachmentUrl, { responseType: 'blob' });
    const disposition = response.headers?.['content-disposition'] as string | undefined;
    let fileName = attachmentUrl.split('/').pop() || 'leave-document';
    if (disposition) {
      const match = disposition.match(/filename="?([^";]+)"?/i);
      if (match?.[1]) {
        fileName = match[1];
      }
    }
    const blobUrl = window.URL.createObjectURL(
      new Blob([response.data], { type: String(response.headers?.['content-type'] || 'application/octet-stream') })
    );
    const link = document.createElement('a');
    link.href = blobUrl;
    link.setAttribute('download', fileName);
    document.body.appendChild(link);
    link.click();
    link.remove();
    window.URL.revokeObjectURL(blobUrl);
  },

  // 3. Department Overlap Check
  getDepartmentOverlap: async (startDate: string, endDate: string, departmentId?: string): Promise<DepartmentOverlapItem[]> => {
    const params = new URLSearchParams();
    if (startDate && startDate !== 'undefined' && startDate !== 'null') params.append('startDate', startDate);
    if (endDate && endDate !== 'undefined' && endDate !== 'null') params.append('endDate', endDate);
    if (departmentId && departmentId !== 'undefined' && departmentId !== 'null') params.append('departmentId', departmentId);
    const queryString = params.toString() ? `?${params.toString()}` : '';
    const res = await apiClient.get<ApiResponse<DepartmentOverlapItem[]>>(`/api/leave/requests/department-overlap${queryString}`);
    return Array.isArray(res.data?.data) ? res.data.data : [];
  },

  // 6. External Calendar (.ics) Download
  downloadCalendarIcs: async (requestId: string): Promise<Blob> => {
    const res = await apiClient.get(`/api/leave/requests/${requestId}/calendar.ics`, {
      responseType: 'blob',
    });
    return res.data;
  },

  // 4. Compensatory Off (Comp-Off)
  submitCompOff: async (payload: SubmitCompOffRequestDto): Promise<CompOffRequest> => {
    const res = await apiClient.post<ApiResponse<CompOffRequest>>('/api/leave/comp-off/request', payload);
    return res.data.data;
  },

  getMyCompOffRequests: async (): Promise<CompOffRequest[]> => {
    const res = await apiClient.get<ApiResponse<CompOffRequest[]>>('/api/leave/comp-off/my-requests');
    return res.data.data;
  },

  getPendingCompOffRequests: async (): Promise<CompOffRequest[]> => {
    const res = await apiClient.get<ApiResponse<CompOffRequest[]>>('/api/leave/comp-off/pending');
    return res.data.data;
  },

  getAllCompOffRequests: async (): Promise<CompOffRequest[]> => {
    const res = await apiClient.get<ApiResponse<CompOffRequest[]>>('/api/leave/comp-off/all');
    return res.data.data;
  },

  approveCompOff: async (id: string, comments?: string): Promise<CompOffRequest> => {
    const res = await apiClient.post<ApiResponse<CompOffRequest>>(`/api/leave/comp-off/${id}/approve`, { comments });
    return res.data.data;
  },

  rejectCompOff: async (id: string, comments?: string): Promise<CompOffRequest> => {
    const res = await apiClient.post<ApiResponse<CompOffRequest>>(`/api/leave/comp-off/${id}/reject`, { comments });
    return res.data.data;
  },

  // 8. Leave Encashment
  submitEncashment: async (payload: SubmitEncashmentRequestDto): Promise<LeaveEncashmentRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveEncashmentRequest>>('/api/leave/encashment/request', payload);
    return res.data.data;
  },

  getMyEncashmentRequests: async (): Promise<LeaveEncashmentRequest[]> => {
    const res = await apiClient.get<ApiResponse<LeaveEncashmentRequest[]>>('/api/leave/encashment/my-requests');
    return res.data.data;
  },

  getPendingEncashmentRequests: async (): Promise<LeaveEncashmentRequest[]> => {
    const res = await apiClient.get<ApiResponse<LeaveEncashmentRequest[]>>('/api/leave/encashment/pending');
    return res.data.data;
  },

  getAllEncashmentRequests: async (): Promise<LeaveEncashmentRequest[]> => {
    const res = await apiClient.get<ApiResponse<LeaveEncashmentRequest[]>>('/api/leave/encashment/all');
    return res.data.data;
  },

  approveEncashment: async (id: string, comments?: string): Promise<LeaveEncashmentRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveEncashmentRequest>>(`/api/leave/encashment/${id}/approve`, { comments });
    return res.data.data;
  },

  rejectEncashment: async (id: string, comments?: string): Promise<LeaveEncashmentRequest> => {
    const res = await apiClient.post<ApiResponse<LeaveEncashmentRequest>>(`/api/leave/encashment/${id}/reject`, { comments });
    return res.data.data;
  },

  getTeamCapacity: async (startDate?: string, endDate?: string, departmentId?: string): Promise<TeamCapacityDay[]> => {
    const params = new URLSearchParams();
    if (startDate && startDate !== 'undefined' && startDate !== 'null') params.append('startDate', startDate);
    if (endDate && endDate !== 'undefined' && endDate !== 'null') params.append('endDate', endDate);
    if (departmentId && departmentId !== 'undefined' && departmentId !== 'null') params.append('departmentId', departmentId);
    const queryString = params.toString() ? `?${params.toString()}` : '';
    const res = await apiClient.get<ApiResponse<TeamCapacityDay[]>>(`/api/leave/requests/team-capacity${queryString}`);
    return Array.isArray(res.data?.data) ? res.data.data : [];
  },

  downloadMyLeavesIcs: async (): Promise<void> => {
    const res = await apiClient.get('/api/leave/calendar/my-leaves.ics', { responseType: 'blob' });
    const url = window.URL.createObjectURL(new Blob([res.data], { type: 'text/calendar' }));
    const link = document.createElement('a');
    link.href = url;
    link.setAttribute('download', 'my_approved_leaves.ics');
    document.body.appendChild(link);
    link.click();
    link.parentNode?.removeChild(link);
    window.URL.revokeObjectURL(url);
  },

  downloadDepartmentLeavesIcs: async (): Promise<void> => {
    const res = await apiClient.get('/api/leave/calendar/department.ics', { responseType: 'blob' });
    const url = window.URL.createObjectURL(new Blob([res.data], { type: 'text/calendar' }));
    const link = document.createElement('a');
    link.href = url;
    link.setAttribute('download', 'department_leaves.ics');
    document.body.appendChild(link);
    link.click();
    link.parentNode?.removeChild(link);
    window.URL.revokeObjectURL(url);
  },

  createLeaveType: async (payload: {
    name: string;
    code: string;
    description?: string;
    isPaid: boolean;
    requiresAttachment: boolean;
    isEncashable: boolean;
    eligibleGender?: string;
  }): Promise<LeaveType> => {
    const res = await apiClient.post<ApiResponse<LeaveType>>('/api/leave/types', payload);
    return res.data.data;
  },

  deactivateLeaveType: async (id: string): Promise<LeaveType> => {
    const res = await apiClient.patch<ApiResponse<LeaveType>>(`/api/leave/types/${id}/deactivate`);
    return res.data.data;
  },

  getPolicies: async (): Promise<LeavePolicy[]> => {
    const res = await apiClient.get<ApiResponse<LeavePolicy[]>>('/api/leave/policies');
    return Array.isArray(res.data?.data) ? res.data.data : [];
  },

  createOrUpdatePolicy: async (payload: {
    leaveTypeId: string;
    policyName: string;
    annualAllowance: number;
    monthlyAccrualRate: number;
    maxCarryoverDays: number;
    carryoverExpiryMonths: number;
    effectiveYear: number;
  }): Promise<LeavePolicy> => {
    const res = await apiClient.post<ApiResponse<LeavePolicy>>('/api/leave/policies', payload);
    return res.data.data;
  },

  adjustBalance: async (
    balanceId: string,
    payload: {
      transactionType: 'MANUAL_ADJUSTMENT' | 'DEDUCTION' | 'REVERSAL' | 'CARRYOVER_RESET';
      amountDays: number;
      description: string;
    }
  ): Promise<LeaveBalance> => {
    const res = await apiClient.post<ApiResponse<LeaveBalance>>(`/api/leave/balances/${balanceId}/adjust`, payload);
    return res.data.data;
  },
};
