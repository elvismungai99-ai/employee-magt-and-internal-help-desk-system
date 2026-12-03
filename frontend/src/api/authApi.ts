import { apiClient } from './client';
import { ApiResponse, AuthResponseData, Department, UserProfile } from '../types';

export interface LoginPayload {
  email: string;
  password: string;
}

export interface RegisterPayload {
  firstName: string;
  lastName: string;
  email: string;
  password: string;
  phone?: string;
  jobTitle?: string;
  gender?: string;
  departmentId?: string;
  role?: string;
  roles?: string[];
}

export const authApi = {
  login: async (payload: LoginPayload): Promise<AuthResponseData> => {
    const res = await apiClient.post<ApiResponse<AuthResponseData>>('/api/auth/login', payload);
    if (!res.data?.data?.accessToken) {
      throw new Error('Authentication API returned an unexpected response. Verify VITE_API_BASE_URL and backend connectivity.');
    }
    return res.data.data;
  },

  register: async (payload: RegisterPayload) => {
    const res = await apiClient.post<ApiResponse<any>>('/api/auth/register', payload);
    return res.data;
  },

  getBootstrapStatus: async (): Promise<{ requiresInitialAdmin: boolean }> => {
    const res = await apiClient.get<ApiResponse<{ requiresInitialAdmin: boolean }>>('/api/auth/bootstrap-status');
    return res.data?.data ?? { requiresInitialAdmin: false };
  },

  refresh: async (refreshToken: string): Promise<AuthResponseData> => {
    const res = await apiClient.post<ApiResponse<AuthResponseData>>('/api/auth/refresh', { refreshToken });
    if (!res.data?.data?.accessToken) {
      throw new Error('Token refresh API returned an unexpected response.');
    }
    return res.data.data;
  },

  changePassword: async (currentPassword: string, newPassword: string): Promise<void> => {
    await apiClient.post<ApiResponse<void>>('/api/auth/change-password', {
      currentPassword,
      newPassword,
    });
  },

  forgotPassword: async (email: string): Promise<string> => {
    const res = await apiClient.post<ApiResponse<void>>('/api/auth/forgot-password', { email });
    return res.data?.message || 'If an active account exists for that email, password reset instructions have been issued.';
  },

  resetPasswordWithToken: async (token: string, newPassword: string): Promise<string> => {
    const res = await apiClient.post<ApiResponse<void>>('/api/auth/reset-password', {
      token,
      newPassword,
    });
    return res.data?.message || 'Password has been reset successfully.';
  },

  logout: async (refreshToken?: string | null): Promise<void> => {
    try {
      await apiClient.post<ApiResponse<void>>('/api/auth/logout', { refreshToken });
    } catch {
      // Ignored if token invalid/expired, local state will still clear
    }
  },

  getCurrentUser: async (): Promise<UserProfile> => {
    const res = await apiClient.get<ApiResponse<UserProfile>>('/api/identity/users/me');
    return res.data.data;
  },

  getDepartments: async (): Promise<Department[]> => {
    const res = await apiClient.get<ApiResponse<Department[]>>('/api/identity/departments');
    return res.data.data;
  },

  getColleagues: async (): Promise<UserProfile[]> => {
    const res = await apiClient.get<ApiResponse<UserProfile[]>>('/api/identity/users/colleagues');
    return res.data.data;
  },
};
