import axios, { AxiosError, InternalAxiosRequestConfig } from 'axios';
import { ApiResponse, AuthResponseData } from '../types';

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '';

const ACCESS_TOKEN_KEY = 'auth_access_token';
const REFRESH_TOKEN_KEY = 'auth_refresh_token';
const AUTH_BROADCAST_CHANNEL = 'workhub_auth_channel';

let inMemoryAccessToken: string | null = null;
let logoutCallback: (() => void) | null = null;

const authChannel: BroadcastChannel | null =
  typeof window !== 'undefined' && 'BroadcastChannel' in window
    ? new BroadcastChannel(AUTH_BROADCAST_CHANNEL)
    : null;

if (authChannel) {
  authChannel.onmessage = (event) => {
    const msg = event.data;
    if (msg?.type === 'TOKENS_UPDATED') {
      inMemoryAccessToken = msg.accessToken || null;
      if (msg.accessToken) {
        sessionStorage.setItem(ACCESS_TOKEN_KEY, msg.accessToken);
        if (msg.persistent) {
          localStorage.setItem(ACCESS_TOKEN_KEY, msg.accessToken);
        }
      }
      if (msg.refreshToken) {
        sessionStorage.setItem(REFRESH_TOKEN_KEY, msg.refreshToken);
        if (msg.persistent) {
          localStorage.setItem(REFRESH_TOKEN_KEY, msg.refreshToken);
        }
      }
    } else if (msg?.type === 'LOGOUT') {
      inMemoryAccessToken = null;
      sessionStorage.removeItem(ACCESS_TOKEN_KEY);
      sessionStorage.removeItem(REFRESH_TOKEN_KEY);
      localStorage.removeItem(ACCESS_TOKEN_KEY);
      localStorage.removeItem(REFRESH_TOKEN_KEY);
      if (logoutCallback) logoutCallback();
    }
  };
}

export const setAccessToken = (token: string | null, persistent?: boolean) => {
  inMemoryAccessToken = token;
  if (token) {
    sessionStorage.setItem(ACCESS_TOKEN_KEY, token);
    if (persistent || isPersistentSession()) {
      localStorage.setItem(ACCESS_TOKEN_KEY, token);
    }
  } else {
    sessionStorage.removeItem(ACCESS_TOKEN_KEY);
    localStorage.removeItem(ACCESS_TOKEN_KEY);
  }
};

export const getAccessToken = (): string | null => {
  if (!inMemoryAccessToken) {
    inMemoryAccessToken =
      sessionStorage.getItem(ACCESS_TOKEN_KEY) ||
      (isPersistentSession() ? localStorage.getItem(ACCESS_TOKEN_KEY) : null);
  }
  return inMemoryAccessToken;
};

export const getStoredRefreshToken = (): string | null => {
  return localStorage.getItem(REFRESH_TOKEN_KEY) || sessionStorage.getItem(REFRESH_TOKEN_KEY);
};

export const isPersistentSession = (): boolean => {
  return !!localStorage.getItem(REFRESH_TOKEN_KEY);
};

export const setStoredRefreshToken = (token: string | null, persistent: boolean = false) => {
  if (token) {
    if (persistent) {
      localStorage.setItem(REFRESH_TOKEN_KEY, token);
    } else {
      localStorage.removeItem(REFRESH_TOKEN_KEY);
    }
    sessionStorage.setItem(REFRESH_TOKEN_KEY, token);
  } else {
    localStorage.removeItem(REFRESH_TOKEN_KEY);
    sessionStorage.removeItem(REFRESH_TOKEN_KEY);
    localStorage.removeItem(ACCESS_TOKEN_KEY);
    sessionStorage.removeItem(ACCESS_TOKEN_KEY);
  }
};

export const broadcastLogout = () => {
  authChannel?.postMessage({ type: 'LOGOUT' });
};

let sharedRefreshPromise: Promise<AuthResponseData> | null = null;

/**
 * Coordinates token refresh across all tabs using Web Locks (navigator.locks)
 * and BroadcastChannel so opening multiple tabs shares one refresh call.
 */
export const refreshSessionShared = async (): Promise<AuthResponseData> => {
  if (sharedRefreshPromise) {
    return sharedRefreshPromise;
  }

  const runRefresh = async (): Promise<AuthResponseData> => {
    const tokenBeforeLock = getStoredRefreshToken();
    if (!tokenBeforeLock) {
      throw new Error('No refresh token available');
    }

    const executeLocked = async (): Promise<AuthResponseData> => {
      const currentRefreshToken = getStoredRefreshToken();
      if (!currentRefreshToken) {
        throw new Error('No refresh token available');
      }

      // If another tab already rotated the token while we waited for the lock, adopt it
      const sharedAccess = localStorage.getItem(ACCESS_TOKEN_KEY);
      if (currentRefreshToken !== tokenBeforeLock && sharedAccess) {
        setAccessToken(sharedAccess, true);
        return {
          accessToken: sharedAccess,
          refreshToken: currentRefreshToken,
          tokenType: 'Bearer',
          expiresIn: 1800,
          userId: '',
          email: '',
          fullName: '',
          roles: [],
        };
      }

      const wasPersistent = isPersistentSession();
      const refreshResponse = await axios.post<ApiResponse<AuthResponseData>>(
        `${API_BASE_URL}/api/auth/refresh`,
        { refreshToken: currentRefreshToken },
        { headers: { 'Content-Type': 'application/json' } }
      );
      const newAuth = refreshResponse.data.data;
      setAccessToken(newAuth.accessToken, wasPersistent);
      setStoredRefreshToken(newAuth.refreshToken, wasPersistent);
      authChannel?.postMessage({
        type: 'TOKENS_UPDATED',
        accessToken: newAuth.accessToken,
        refreshToken: newAuth.refreshToken,
        persistent: wasPersistent,
      });
      return newAuth;
    };

    if (typeof navigator !== 'undefined' && navigator.locks?.request) {
      return navigator.locks.request('workhub_auth_refresh', executeLocked);
    }
    return executeLocked();
  };

  sharedRefreshPromise = runRefresh().finally(() => {
    sharedRefreshPromise = null;
  });
  return sharedRefreshPromise;
};

export const registerLogoutCallback = (cb: () => void) => {
  logoutCallback = cb;
};

export const apiClient = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
});

// Request Interceptor: Attach Access Token
apiClient.interceptors.request.use(
  (config: InternalAxiosRequestConfig) => {
    const token = getAccessToken();
    if (token && config.headers) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// Response Interceptor: Handle 401 with Token Refresh
let isRefreshing = false;
let failedQueue: Array<{
  resolve: (value?: unknown) => void;
  reject: (reason?: unknown) => void;
}> = [];

const processQueue = (error: unknown, token: string | null = null) => {
  failedQueue.forEach((promise) => {
    if (error) {
      promise.reject(error);
    } else {
      promise.resolve(token);
    }
  });
  failedQueue = [];
};

apiClient.interceptors.response.use(
  (response) => response,
  async (error: AxiosError) => {
    const originalRequest = error.config as InternalAxiosRequestConfig & { _retry?: boolean; _retryCount?: number };

    // Handle backend cold-boot / transient 502/503 gateway errors from Vercel frontend
    const isNetworkOrGatewayError =
      !error.response ||
      error.code === 'ERR_NETWORK' ||
      error.code === 'ECONNABORTED' ||
      error.response?.status === 502 ||
      error.response?.status === 503 ||
      error.response?.status === 504;

    // Only retry safe/idempotent endpoints (never retry POST /api/auth/login to avoid tripping brute-force lockouts)
    const method = originalRequest?.method?.toLowerCase();
    const isRetryableEndpoint =
      method === 'get' ||
      originalRequest?.url?.includes('/api/auth/ping') ||
      originalRequest?.url?.includes('/api/admin/jobs/');

    if (originalRequest && isNetworkOrGatewayError && isRetryableEndpoint) {
      originalRequest._retryCount = (originalRequest._retryCount || 0) + 1;
      if (originalRequest._retryCount <= 3) {
        const backoffMs = originalRequest._retryCount * 3000;
        await new Promise((resolve) => setTimeout(resolve, backoffMs));
        return apiClient(originalRequest);
      }
    }

    // Avoid infinite loop if refresh endpoint itself failed or request already retried
    if (
      error.response?.status === 401 &&
      originalRequest &&
      !originalRequest._retry &&
      !originalRequest.url?.includes('/api/auth/refresh') &&
      !originalRequest.url?.includes('/api/auth/login')
    ) {
      const refreshToken = getStoredRefreshToken();

      if (!refreshToken) {
        setAccessToken(null);
        setStoredRefreshToken(null);
        if (logoutCallback) logoutCallback();
        if (typeof window !== 'undefined' && !window.location.pathname.includes('/login')) {
          window.location.href = '/login?expired=true';
        }
        return Promise.reject(error);
      }

      if (isRefreshing) {
        return new Promise((resolve, reject) => {
          failedQueue.push({ resolve, reject });
        })
          .then((token) => {
            if (originalRequest.headers) {
              originalRequest.headers.Authorization = `Bearer ${token}`;
            }
            return apiClient(originalRequest);
          })
          .catch((err) => Promise.reject(err));
      }

      originalRequest._retry = true;
      isRefreshing = true;

      try {
        const newAuth = await refreshSessionShared();

        processQueue(null, newAuth.accessToken);

        if (originalRequest.headers) {
          originalRequest.headers.Authorization = `Bearer ${newAuth.accessToken}`;
        }
        return apiClient(originalRequest);
      } catch (refreshErr) {
        processQueue(refreshErr, null);
        setAccessToken(null);
        setStoredRefreshToken(null);
        if (logoutCallback) logoutCallback();
        if (typeof window !== 'undefined' && !window.location.pathname.includes('/login')) {
          window.location.href = '/login?expired=true';
        }
        return Promise.reject(refreshErr);
      } finally {
        isRefreshing = false;
      }
    }

    if (!error.response && (error.code === 'ERR_NETWORK' || error.message === 'Network Error')) {
      const currentOrigin = typeof window !== 'undefined' ? window.location.origin : '';
      error.message = API_BASE_URL
        ? `Cannot reach the backend server at ${API_BASE_URL}. Ensure the backend service is running and try again.`
        : `Cannot reach the dev server at ${currentOrigin}. Ensure ./start-dev.sh is running and open http://localhost:5173.`;
    }

    return Promise.reject(error);
  }
);

const COMMON_WEAK_PASSWORDS = new Set([
  '12345678',
  '123456789',
  '1234567890',
  'password',
  'password1',
  'password123',
  'qwerty123',
  'admin123',
  'letmein123',
  'welcome1',
]);

export const validateStrongPassword = (password: string): string | null => {
  if (!password || password.length < 8 || password.length > 72) {
    return 'Password must be 8–72 characters long.';
  }
  if (/\s/.test(password)) {
    return 'Password cannot contain spaces or whitespace.';
  }
  if (COMMON_WEAK_PASSWORDS.has(password.toLowerCase())) {
    return 'This password is too common. Choose a stronger password.';
  }
  if (!/[A-Z]/.test(password) || !/[a-z]/.test(password) || !/[0-9]/.test(password) || !/[^A-Za-z0-9]/.test(password)) {
    return 'Password must include uppercase, lowercase, a digit, and a special character (e.g., !@#$%).';
  }
  return null;
};

export const getApiErrorMessage = (err: any, fallback: string): string => {
  const payload = err?.response?.data;
  const baseMessage = typeof payload?.message === 'string' && payload.message.trim() ? payload.message.trim() : '';
  const fieldErrors = payload?.data;

  if (fieldErrors && typeof fieldErrors === 'object' && !Array.isArray(fieldErrors)) {
    const entries = Object.values(fieldErrors).filter((v): v is string => typeof v === 'string' && v.trim().length > 0);
    if (entries.length > 0) {
      if (!baseMessage || baseMessage === 'Validation failed') {
        return entries.join('; ');
      }
      return baseMessage;
    }
  }

  if (baseMessage) {
    return baseMessage;
  }
  if (typeof err?.message === 'string' && err.message.trim() && !/^Request failed with status code \d+$/.test(err.message)) {
    return err.message;
  }
  return fallback;
};
