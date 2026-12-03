import React, { createContext, useContext, useState, useEffect, useCallback } from 'react';
import { authApi, LoginPayload, RegisterPayload } from '../api/authApi';
import {
  getAccessToken,
  getStoredRefreshToken,
  refreshSessionShared,
  setAccessToken,
  setStoredRefreshToken,
  broadcastLogout,
  registerLogoutCallback
} from '../api/client';
import { AuthResponseData, UserProfile, UserRole } from '../types';

interface AuthContextType {
  user: UserProfile | null;
  roles: string[];
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (payload: LoginPayload, rememberMe?: boolean) => Promise<AuthResponseData>;
  register: (payload: RegisterPayload, rememberMe?: boolean) => Promise<any>;
  logout: () => Promise<void>;
  hasRole: (role: UserRole | string) => boolean;
  hasAnyRole: (roles: string[]) => boolean;
  refreshUserProfile: () => Promise<void>;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<UserProfile | null>(null);
  const [roles, setRoles] = useState<string[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);

  const clearAuthState = useCallback(() => {
    setAccessToken(null);
    setStoredRefreshToken(null);
    setUser(null);
    setRoles([]);
  }, []);

  const fetchProfile = useCallback(async (rethrowOnError: boolean = false) => {
    try {
      const profile = await authApi.getCurrentUser();
      setUser(profile);
      setRoles(profile.roles || []);
    } catch (err) {
      console.error('Failed to load user profile', err);
      clearAuthState();
      if (rethrowOnError) {
        throw err;
      }
    }
  }, [clearAuthState]);

  // Initial load: Attempt session restoration if refresh token is present
  useEffect(() => {
    registerLogoutCallback(() => {
      clearAuthState();
    });

    const initAuth = async () => {
      const existingAccessToken = getAccessToken();
      const storedRefreshToken = getStoredRefreshToken();
      if (existingAccessToken) {
        try {
          await fetchProfile(true);
          setIsLoading(false);
          return;
        } catch {
          // Fall through to coordinated refresh if existing access token expired
        }
      }
      if (storedRefreshToken) {
        try {
          const authData = await refreshSessionShared();
          if (authData.roles && authData.roles.length > 0) {
            setRoles(authData.roles);
          }
          await fetchProfile(false);
        } catch {
          clearAuthState();
        }
      }
      setIsLoading(false);
    };

    initAuth();
  }, [clearAuthState, fetchProfile]);

  const login = async (payload: LoginPayload, rememberMe: boolean = false): Promise<AuthResponseData> => {
    setIsLoading(true);
    try {
      const authData = await authApi.login(payload);
      setStoredRefreshToken(authData.refreshToken, rememberMe);
      setAccessToken(authData.accessToken, rememberMe);
      setRoles(authData.roles || []);

      // Fetch full profile details; rethrow on failure so LoginPage surfaces the error instead of silently redirecting back
      await fetchProfile(true);
      return authData;
    } finally {
      setIsLoading(false);
    }
  };

  const register = async (payload: RegisterPayload, _rememberMe: boolean = false) => {
    setIsLoading(true);
    try {
      return await authApi.register(payload);
    } finally {
      setIsLoading(false);
    }
  };

  const logout = async () => {
    const refreshToken = getStoredRefreshToken();
    try {
      await authApi.logout(refreshToken);
    } finally {
      clearAuthState();
      broadcastLogout();
    }
  };

  const hasRole = (role: UserRole | string): boolean => {
    if (!role || !roles || roles.length === 0) return false;
    const cleanTarget = String(role).toUpperCase().replace(/^ROLE_/, '').trim();
    return roles.some((r) => String(r || '').toUpperCase().replace(/^ROLE_/, '').trim() === cleanTarget);
  };

  const hasAnyRole = (targetRoles: string[]): boolean => {
    if (!targetRoles || targetRoles.length === 0) return false;
    return targetRoles.some((r) => hasRole(r));
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        roles,
        isAuthenticated: !!user,
        isLoading,
        login,
        register,
        logout,
        hasRole,
        hasAnyRole,
        refreshUserProfile: fetchProfile,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = (): AuthContextType => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
