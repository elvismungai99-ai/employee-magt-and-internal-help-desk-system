import { apiClient } from './client';
import { 
  ApiResponse, 
  CreateTicketDto, 
  QueueMember,
  SlaPolicy,
  SupportQueue, 
  Ticket, 
  TicketAttachment,
  TicketCategory, 
  TicketComment 
} from '../types';

export const helpdeskApi = {
  getCategories: async (): Promise<TicketCategory[]> => {
    const res = await apiClient.get<ApiResponse<TicketCategory[]>>('/api/helpdesk/categories');
    return res.data.data;
  },

  getQueues: async (): Promise<SupportQueue[]> => {
    const res = await apiClient.get<ApiResponse<SupportQueue[]>>('/api/helpdesk/queues');
    return res.data.data;
  },

  getMyTickets: async (): Promise<Ticket[]> => {
    const res = await apiClient.get<ApiResponse<Ticket[]>>('/api/helpdesk/tickets/my-tickets');
    return res.data.data;
  },

  getQueueTickets: async (queueId?: string): Promise<Ticket[]> => {
    const url = queueId ? `/api/helpdesk/tickets/queue?queueId=${queueId}` : '/api/helpdesk/tickets/queue';
    const res = await apiClient.get<ApiResponse<Ticket[]>>(url);
    return res.data.data;
  },

  getTicketById: async (id: string): Promise<Ticket> => {
    const res = await apiClient.get<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${id}`);
    return res.data.data;
  },

  createTicket: async (payload: CreateTicketDto): Promise<Ticket> => {
    const res = await apiClient.post<ApiResponse<Ticket>>('/api/helpdesk/tickets', payload);
    return res.data.data;
  },

  assignTicket: async (id: string, agentUserId: string, reason?: string): Promise<Ticket> => {
    const res = await apiClient.post<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${id}/assign`, {
      agentUserId,
      reason,
    });
    return res.data.data;
  },

  addComment: async (id: string, content: string, isInternalNote: boolean): Promise<TicketComment> => {
    const res = await apiClient.post<ApiResponse<TicketComment>>(`/api/helpdesk/tickets/${id}/comments`, {
      content,
      isInternalNote,
    });
    return res.data.data;
  },

  resolveTicket: async (id: string, resolutionNotes?: string): Promise<Ticket> => {
    const res = await apiClient.post<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${id}/resolve`, {
      resolutionNotes,
    });
    return res.data.data;
  },

  closeTicket: async (id: string, feedback?: string): Promise<Ticket> => {
    const res = await apiClient.post<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${id}/close`, {
      feedback,
    });
    return res.data.data;
  },

  reopenTicket: async (id: string, reason?: string): Promise<Ticket> => {
    const res = await apiClient.post<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${id}/reopen`, {
      reason,
    });
    return res.data.data;
  },

  uploadAttachment: async (ticketId: string, file: File, commentId?: string): Promise<TicketAttachment> => {
    const formData = new FormData();
    formData.append('file', file);
    if (commentId) {
      formData.append('commentId', commentId);
    }
    const res = await apiClient.post<ApiResponse<TicketAttachment>>(
      `/api/helpdesk/tickets/${ticketId}/attachments/upload`,
      formData,
      {
        headers: {
          'Content-Type': 'multipart/form-data',
        },
      }
    );
    return res.data.data;
  },

  downloadAttachment: async (ticketId: string, attachmentId: string, fileName: string): Promise<void> => {
    const response = await apiClient.get(`/api/helpdesk/tickets/${ticketId}/attachments/${attachmentId}/download`, {
      responseType: 'blob',
    });
    const url = window.URL.createObjectURL(new Blob([response.data]));
    const link = document.createElement('a');
    link.href = url;
    link.setAttribute('download', fileName);
    document.body.appendChild(link);
    link.click();
    link.parentNode?.removeChild(link);
    window.URL.revokeObjectURL(url);
  },

  updateStatus: async (id: string, status: string): Promise<Ticket> => {
    const res = await apiClient.patch<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${id}/status`, { status });
    return res.data.data;
  },

  submitCsat: async (ticketId: string, rating: number, feedback?: string): Promise<Ticket> => {
    const res = await apiClient.post<ApiResponse<Ticket>>(`/api/helpdesk/tickets/${ticketId}/csat`, {
      rating,
      feedback,
    });
    return res.data.data;
  },

  createQueue: async (payload: { name: string; description?: string; emailAlias?: string }): Promise<SupportQueue> => {
    const res = await apiClient.post<ApiResponse<SupportQueue>>('/api/helpdesk/queues', payload);
    return res.data.data;
  },

  getQueueMembers: async (queueId: string): Promise<QueueMember[]> => {
    const res = await apiClient.get<ApiResponse<QueueMember[]>>(`/api/helpdesk/queues/${queueId}/members`);
    return Array.isArray(res.data?.data) ? res.data.data : [];
  },

  addQueueMember: async (queueId: string, agentUserId: string): Promise<QueueMember> => {
    const res = await apiClient.post<ApiResponse<QueueMember>>(`/api/helpdesk/queues/${queueId}/members`, { agentUserId });
    return res.data.data;
  },

  removeQueueMember: async (queueId: string, agentUserId: string): Promise<void> => {
    await apiClient.delete(`/api/helpdesk/queues/${queueId}/members/${agentUserId}`);
  },

  createCategory: async (payload: {
    name: string;
    code: string;
    description?: string;
    defaultPriority: string;
    defaultQueueId?: string;
  }): Promise<TicketCategory> => {
    const res = await apiClient.post<ApiResponse<TicketCategory>>('/api/helpdesk/categories', payload);
    return res.data.data;
  },

  getSlaPolicies: async (): Promise<SlaPolicy[]> => {
    const res = await apiClient.get<ApiResponse<SlaPolicy[]>>('/api/helpdesk/sla-policies');
    return Array.isArray(res.data?.data) ? res.data.data : [];
  },

  createSlaPolicy: async (payload: {
    name: string;
    priority: string;
    firstResponseTargetMinutes: number;
    resolutionTargetMinutes: number;
  }): Promise<SlaPolicy> => {
    const res = await apiClient.post<ApiResponse<SlaPolicy>>('/api/helpdesk/sla-policies', payload);
    return res.data.data;
  },

  updateSlaPolicy: async (
    id: string,
    payload: {
      name: string;
      priority: string;
      firstResponseTargetMinutes: number;
      resolutionTargetMinutes: number;
    }
  ): Promise<SlaPolicy> => {
    const res = await apiClient.put<ApiResponse<SlaPolicy>>(`/api/helpdesk/sla-policies/${id}`, payload);
    return res.data.data;
  },
};
