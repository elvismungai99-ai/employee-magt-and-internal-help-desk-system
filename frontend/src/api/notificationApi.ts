import { apiClient } from './client';
import { ApiResponse } from '../types';

export interface NotificationItem {
  id: string;
  title: string;
  message: string;
  eventType: string;
  status?: string;
  link: string;
  read: boolean;
  createdAt: string;
  readAt?: string | null;
}

export const notificationApi = {
  getMyNotifications: async (): Promise<NotificationItem[]> => {
    const res = await apiClient.get<ApiResponse<NotificationItem[]>>('/api/notifications/my');
    return Array.isArray(res.data?.data) ? res.data.data : [];
  },

  markAsRead: async (id: string): Promise<void> => {
    await apiClient.post(`/api/notifications/${id}/read`);
  },

  markAllAsRead: async (): Promise<void> => {
    await apiClient.post('/api/notifications/read-all');
  },
};
