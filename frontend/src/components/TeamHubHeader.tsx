import React, { useState, useRef, useEffect } from 'react';
import { Link, useNavigate, useLocation } from 'react-router-dom';
import {
  Menu,
  LogOut,
  ChevronDown,
  User,
  Shield,
  LifeBuoy,
  CalendarDays,
  Plus,
  Bell,
  CheckCircle2,
  Check,
  KeyRound,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { ThemeToggle } from './ThemeToggle';
import { notificationApi, NotificationItem } from '../api/notificationApi';
import { authApi } from '../api/authApi';
import { getApiErrorMessage } from '../api/client';
import { Modal } from './Modal';
import { Alert } from './Alert';
import { formatShortDateTime } from '../utils/dateFormat';

interface TeamHubHeaderProps {
  onToggleMobileMenu?: () => void;
  title?: string;
  breadcrumb?: string;
}

export const TeamHubHeader: React.FC<TeamHubHeaderProps> = ({
  onToggleMobileMenu,
  title = 'Leave Management',
}) => {
  const { user, logout, roles, hasRole } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();

  const [userDropdownOpen, setUserDropdownOpen] = useState(false);
  const [quickActionOpen, setQuickActionOpen] = useState(false);
  const [notificationsOpen, setNotificationsOpen] = useState(false);

  const dropdownRef = useRef<HTMLDivElement>(null);
  const quickActionRef = useRef<HTMLDivElement>(null);
  const notificationsRef = useRef<HTMLDivElement>(null);

  const [notifications, setNotifications] = useState<NotificationItem[]>([]);
  const [changePwdOpen, setChangePwdOpen] = useState(false);
  const [pwdForm, setPwdForm] = useState({ currentPassword: '', newPassword: '', confirmPassword: '' });
  const [pwdSubmitting, setPwdSubmitting] = useState(false);
  const [pwdBanner, setPwdBanner] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  const loadNotifications = async () => {
    if (!user?.id) return;
    try {
      const items = await notificationApi.getMyNotifications();
      setNotifications(items);
    } catch {
      setNotifications([]);
    }
  };

  useEffect(() => {
    loadNotifications();
  }, [user?.id, location.pathname]);

  // Close popovers on click outside
  useEffect(() => {
    const handleClickOutside = (e: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(e.target as Node)) {
        setUserDropdownOpen(false);
      }
      if (quickActionRef.current && !quickActionRef.current.contains(e.target as Node)) {
        setQuickActionOpen(false);
      }
      if (notificationsRef.current && !notificationsRef.current.contains(e.target as Node)) {
        setNotificationsOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  const displayName = user?.fullName || 'User Account';
  const roleDisplay = roles.includes('HR_ADMIN')
    ? 'HR Administrator'
    : roles.includes('LINE_MANAGER')
    ? 'Line Manager'
    : roles.includes('SUPPORT_AGENT')
    ? 'Support Agent'
    : 'Employee';

  const initials = user
    ? `${user.firstName?.[0] || ''}${user.lastName?.[0] || ''}`.toUpperCase() || 'EM'
    : 'EM';

  const unreadNotifications = (Array.isArray(notifications) ? notifications : []).filter((n) => !n.read);
  const unreadCount = unreadNotifications.length;

  const markSingleRead = async (id: string) => {
    setNotifications((prev) => prev.map((n) => (n.id === id ? { ...n, read: true } : n)));
    try {
      await notificationApi.markAsRead(id);
    } catch {
      // Keep UI responsive; will sync on next load
    }
  };

  const markAllRead = async () => {
    setNotifications((prev) => prev.map((n) => ({ ...n, read: true })));
    try {
      await notificationApi.markAllAsRead();
    } catch {
      // Keep UI responsive; will sync on next load
    }
  };

  const handleNotificationClick = async (item: NotificationItem) => {
    if (!item.read) {
      await markSingleRead(item.id);
    }
    setNotificationsOpen(false);
    navigate(item.link || '/');
  };

  const handleChangePasswordSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setPwdBanner(null);
    if (pwdForm.newPassword !== pwdForm.confirmPassword) {
      setPwdBanner({ type: 'error', message: 'New password and confirmation do not match.' });
      return;
    }
    setPwdSubmitting(true);
    try {
      await authApi.changePassword(pwdForm.currentPassword, pwdForm.newPassword);
      setPwdBanner({
        type: 'success',
        message: 'Password changed successfully. Active sessions on other devices have been revoked.',
      });
      setPwdForm({ currentPassword: '', newPassword: '', confirmPassword: '' });
    } catch (err: any) {
      setPwdBanner({
        type: 'error',
        message: getApiErrorMessage(err, 'Failed to change password. Check your current password and complexity requirements.'),
      });
    } finally {
      setPwdSubmitting(false);
    }
  };

  return (
    <header className="sticky top-0 z-30 flex h-16 items-center justify-between gap-2 border-b border-teal-100 bg-white/95 px-3 sm:px-6 backdrop-blur-md shadow-2xs">
      {/* Left: Mobile Trigger & Page Title */}
      <div className="flex items-center gap-2 sm:gap-3 min-w-0 flex-1">
        {onToggleMobileMenu && (
          <button
            type="button"
            onClick={onToggleMobileMenu}
            className="rounded-lg p-2 text-slate-600 hover:bg-[#f0f9f8] hover:text-[#0d2836] lg:hidden shrink-0"
            aria-label="Toggle navigation drawer"
          >
            <Menu className="h-5 w-5" />
          </button>
        )}

        <div className="min-w-0 flex-1">
          <h1 className="text-sm sm:text-lg font-bold tracking-tight text-[#0d2836] leading-tight truncate">
            {title}
          </h1>
          <div className="hidden sm:flex items-center gap-1.5 text-xs font-medium text-[#155b6e]">
            <Link to="/" className="text-slate-500 hover:text-[#0e4a5c]">
              Dashboard
            </Link>
            <span className="text-slate-300">/</span>
            <span className="font-semibold text-[#0e4a5c] truncate">{title}</span>
          </div>
        </div>
      </div>

      {/* Right: Quick Action Launcher, Notifications & Authenticated Profile */}
      <div className="flex items-center gap-1.5 sm:gap-2.5 shrink-0">
        {/* 1. Global + Create Quick Action */}
        <div className="relative" ref={quickActionRef}>
          <button
            type="button"
            onClick={() => setQuickActionOpen(!quickActionOpen)}
            aria-label="Quick actions"
            aria-expanded={quickActionOpen}
            className="flex h-9 items-center justify-center gap-1.5 px-2.5 sm:px-3 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-xl text-xs font-bold transition shadow-xs cursor-pointer"
          >
            <Plus className="h-4 w-4 shrink-0" />
            <span className="hidden sm:inline">New Action</span>
            <ChevronDown className="hidden sm:inline h-3.5 w-3.5 opacity-80" />
          </button>

          {quickActionOpen && (
            <div className="absolute right-0 mt-2 w-56 max-w-[calc(100vw-1.5rem)] rounded-2xl border border-teal-100 dark:border-[#1e3845] bg-white dark:bg-[#11222b] p-2 shadow-xl z-50">
              <div className="px-3 py-1.5 text-xs font-bold uppercase tracking-wider text-slate-400 dark:text-slate-500">
                Quick Shortcuts
              </div>
              <button
                type="button"
                onClick={() => {
                  setQuickActionOpen(false);
                  navigate('/leave');
                }}
                className="flex items-center gap-2.5 w-full text-left px-3 py-2 text-xs font-semibold text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0e4a5c] dark:hover:text-[#38bdf8] rounded-xl transition"
              >
                <div className="w-7 h-7 rounded-lg bg-[#e3f4f1] dark:bg-[rgba(14,74,92,0.5)] text-[#0e4a5c] dark:text-[#38bdf8] flex items-center justify-center shrink-0">
                  <CalendarDays className="h-3.5 w-3.5" />
                </div>
                <div>
                  <div className="text-slate-900 dark:text-slate-100 font-bold">Request Leave</div>
                  <div className="text-xs text-slate-500 dark:text-slate-400 font-normal">Full or half-day application</div>
                </div>
              </button>

              <button
                type="button"
                onClick={() => {
                  setQuickActionOpen(false);
                  navigate('/helpdesk');
                }}
                className="flex items-center gap-2.5 w-full text-left px-3 py-2 text-xs font-semibold text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0e4a5c] dark:hover:text-[#38bdf8] rounded-xl transition"
              >
                <div className="w-7 h-7 rounded-lg bg-[#e3f4f1] dark:bg-[rgba(14,74,92,0.5)] text-[#0e4a5c] dark:text-[#38bdf8] flex items-center justify-center shrink-0">
                  <LifeBuoy className="h-3.5 w-3.5" />
                </div>
                <div>
                  <div className="text-slate-900 dark:text-slate-100 font-bold">Open Support Ticket</div>
                  <div className="text-xs text-slate-500 dark:text-slate-400 font-normal">IT, HR &amp; facilities support</div>
                </div>
              </button>
            </div>
          )}
        </div>

        {/* 2. Real Notification Center Bell */}
        <div className="relative" ref={notificationsRef}>
          <button
            type="button"
            onClick={() => {
              const next = !notificationsOpen;
              setNotificationsOpen(next);
              if (next) loadNotifications();
            }}
            className="relative flex h-9 w-9 items-center justify-center rounded-xl border border-teal-200/80 dark:border-[#1e3845] bg-white dark:bg-[#11222b] text-slate-600 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0e4a5c] dark:hover:text-[#38bdf8] shadow-2xs transition cursor-pointer"
            aria-label="View notifications"
            aria-expanded={notificationsOpen}
          >
            <Bell className="h-4 w-4" />
            {unreadCount > 0 && (
              <span className="absolute -top-1 -right-1 flex h-4 min-w-4 px-1 items-center justify-center rounded-full bg-rose-500 text-xs font-extrabold text-white leading-none">
                {unreadCount}
              </span>
            )}
          </button>

          {notificationsOpen && (
            <div className="absolute right-0 mt-2 w-80 max-w-[calc(100vw-1.5rem)] rounded-2xl border border-teal-100 dark:border-[#1e3845] bg-white dark:bg-[#11222b] p-3 shadow-xl z-50">
              <div className="flex items-center justify-between pb-2 mb-2 border-b border-teal-50 dark:border-[#1e3845]">
                <div className="flex items-center gap-1.5">
                  <span className="text-xs font-bold text-[#0d2836] dark:text-slate-100">Notifications</span>
                  {unreadCount > 0 && (
                    <span className="text-xs bg-teal-50 dark:bg-[rgba(14,74,92,0.4)] text-[#0e4a5c] dark:text-[#38bdf8] px-2 py-0.5 rounded-full font-bold border border-teal-200/60 dark:border-teal-700/60">
                      {unreadCount}
                    </span>
                  )}
                </div>
                {unreadCount > 0 && (
                  <button
                    type="button"
                    onClick={markAllRead}
                    className="text-xs font-semibold text-[#0e4a5c] dark:text-[#38bdf8] hover:underline cursor-pointer"
                  >
                    Mark all read
                  </button>
                )}
              </div>

              {notifications.length > 0 ? (
                <div className="space-y-2 max-h-72 overflow-y-auto pr-1">
                  {notifications.map((n) => (
                    <div
                      key={n.id}
                      onClick={() => handleNotificationClick(n)}
                      className={`group relative p-2.5 rounded-xl border text-xs transition cursor-pointer ${
                        n.read
                          ? 'border-slate-100 dark:border-[#1e3845] bg-white dark:bg-[#11222b] text-slate-500 dark:text-slate-400'
                          : 'border-teal-200/90 dark:border-[#1e3845] bg-[#f0f9f8] dark:bg-[#0e1c24] text-[#0d2836] dark:text-slate-100 hover:bg-[#e6f4f2] dark:hover:bg-[#162b36]'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-2 font-bold mb-0.5 pr-6">
                        <span className="flex items-center gap-1.5 min-w-0">
                          {!n.read && <span className="w-1.5 h-1.5 rounded-full bg-[#0e4a5c] dark:bg-[#38bdf8] shrink-0" />}
                          <span className="truncate">{n.title}</span>
                        </span>
                      </div>
                      <p className="text-xs text-slate-600 dark:text-slate-300 leading-relaxed">{n.message}</p>
                      <div className="text-xs text-slate-400 dark:text-slate-500 mt-1">
                        {formatShortDateTime(n.createdAt)}
                      </div>

                      {!n.read && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            markSingleRead(n.id);
                          }}
                          title="Mark as read"
                          aria-label="Mark notification as read"
                          className="absolute top-2 right-2 p-1 rounded-lg text-slate-400 hover:text-teal-700 dark:hover:text-[#38bdf8] hover:bg-teal-100/70 dark:hover:bg-[#192f3b] transition cursor-pointer"
                        >
                          <Check className="h-3.5 w-3.5" />
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              ) : (
                <div className="py-7 px-4 text-center">
                  <div className="w-10 h-10 rounded-full bg-teal-50 dark:bg-teal-950/60 text-[#0e4a5c] dark:text-[#38bdf8] flex items-center justify-center mx-auto mb-2 shadow-xs border border-teal-100 dark:border-teal-900/40">
                    <CheckCircle2 className="w-5 h-5" />
                  </div>
                  <p className="text-xs font-bold text-[#0d2836] dark:text-slate-200">
                    No notifications yet
                  </p>
                  <p className="text-xs text-slate-400 dark:text-slate-500 mt-0.5">
                    Real-time leave, approval, and SLA alerts will appear here.
                  </p>
                </div>
              )}
            </div>
          )}
        </div>

        {/* Theme Toggle Button */}
        <ThemeToggle size="sm" />

        {/* 3. User Profile Pill */}
        <div className="relative" ref={dropdownRef}>
          <button
            type="button"
            onClick={() => setUserDropdownOpen(!userDropdownOpen)}
            aria-label="User profile menu"
            aria-expanded={userDropdownOpen}
            className="flex items-center gap-1.5 sm:gap-2 rounded-full border border-teal-200/80 dark:border-[#1e3845] bg-white dark:bg-[#11222b] py-1 pl-1 pr-2 sm:pl-1.5 sm:pr-3 shadow-2xs transition-all hover:border-teal-300 dark:hover:border-teal-700 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] cursor-pointer"
          >
            <div className="flex h-7 w-7 sm:h-8 sm:w-8 items-center justify-center rounded-full bg-[#0e4a5c] font-bold text-xs text-white shadow-inner shrink-0">
              {initials}
            </div>
            <div className="text-left hidden sm:block">
              <p className="text-xs font-bold text-[#0d2836] dark:text-slate-100 leading-tight">
                {displayName}
              </p>
              <p className="text-xs font-medium text-[#155b6e] dark:text-[#38bdf8] leading-tight">
                {roleDisplay}
              </p>
            </div>
            <ChevronDown className="h-3.5 w-3.5 text-slate-400 dark:text-slate-500 hidden sm:inline" />
          </button>

          {/* Profile Dropdown */}
          {userDropdownOpen && (
            <div className="absolute right-0 mt-2 w-64 max-w-[calc(100vw-1.5rem)] rounded-2xl border border-teal-100 dark:border-[#1e3845] bg-white dark:bg-[#11222b] p-2 shadow-xl z-50">
              <div className="px-3 py-2.5 border-b border-teal-50 dark:border-[#1e3845]">
                <p className="text-xs font-bold text-[#0d2836] dark:text-slate-100">{displayName}</p>
                <p className="text-xs text-slate-500 dark:text-slate-400 truncate">{user?.email}</p>
                {user?.employeeCode && (
                  <span className="inline-block mt-1 text-xs font-semibold text-[#0e4a5c] dark:text-[#38bdf8] bg-[#e3f4f1] dark:bg-[rgba(14,74,92,0.4)] px-2 py-0.5 rounded">
                    {user.employeeCode} · {user.department?.name || 'Department'}
                  </span>
                )}
              </div>

              <div className="py-1">
                <Link
                  to="/"
                  onClick={() => setUserDropdownOpen(false)}
                  className="flex items-center gap-2.5 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0d2836] dark:hover:text-white rounded-xl"
                >
                  <User className="h-3.5 w-3.5 text-[#0e4a5c] dark:text-[#38bdf8]" />
                  <span>My Dashboard</span>
                </Link>

                <Link
                  to="/leave"
                  onClick={() => setUserDropdownOpen(false)}
                  className="flex items-center gap-2.5 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0d2836] dark:hover:text-white rounded-xl"
                >
                  <CalendarDays className="h-3.5 w-3.5 text-[#0e4a5c] dark:text-[#38bdf8]" />
                  <span>Leave Portal</span>
                </Link>

                <Link
                  to="/helpdesk"
                  onClick={() => setUserDropdownOpen(false)}
                  className="flex items-center gap-2.5 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0d2836] dark:hover:text-white rounded-xl"
                >
                  <LifeBuoy className="h-3.5 w-3.5 text-[#0e4a5c] dark:text-[#38bdf8]" />
                  <span>Internal Help Desk</span>
                </Link>

                {hasRole('HR_ADMIN') && (
                  <Link
                    to="/admin"
                    onClick={() => setUserDropdownOpen(false)}
                    className="flex items-center gap-2.5 px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0d2836] dark:hover:text-white rounded-xl"
                  >
                    <Shield className="h-3.5 w-3.5 text-[#0e4a5c] dark:text-[#38bdf8]" />
                    <span>Admin Console</span>
                  </Link>
                )}
              </div>

              <div className="border-t border-teal-50 dark:border-[#1e3845] pt-1 space-y-0.5">
                <button
                  type="button"
                  onClick={() => {
                    setUserDropdownOpen(false);
                    setPwdBanner(null);
                    setPwdForm({ currentPassword: '', newPassword: '', confirmPassword: '' });
                    setChangePwdOpen(true);
                  }}
                  className="flex items-center gap-2.5 w-full px-3 py-2 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] hover:text-[#0d2836] dark:hover:text-white rounded-xl transition-colors cursor-pointer"
                >
                  <KeyRound className="h-3.5 w-3.5 text-[#0e4a5c] dark:text-[#38bdf8]" />
                  <span>Change Password</span>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setUserDropdownOpen(false);
                    logout();
                  }}
                  className="flex items-center gap-2.5 w-full px-3 py-2 text-xs font-medium text-rose-600 dark:text-rose-400 hover:bg-rose-50 dark:hover:bg-rose-950/40 rounded-xl transition-colors cursor-pointer"
                >
                  <LogOut className="h-3.5 w-3.5" />
                  <span>Sign Out</span>
                </button>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Self-Service Change Password Modal */}
      <Modal
        isOpen={changePwdOpen}
        onClose={() => !pwdSubmitting && setChangePwdOpen(false)}
        title="Change Password"
        maxWidth="sm"
      >
        <form onSubmit={handleChangePasswordSubmit} className="space-y-4">
          {pwdBanner && (
            <Alert
              type={pwdBanner.type}
              message={pwdBanner.message}
              onClose={() => setPwdBanner(null)}
            />
          )}

          <div>
            <label htmlFor="header-current-password" className="block text-xs font-semibold text-slate-900 dark:text-slate-100 mb-1">
              Current Password <span className="text-rose-500">*</span>
            </label>
            <input
              id="header-current-password"
              type="password"
              required
              autoComplete="current-password"
              value={pwdForm.currentPassword}
              onChange={(e) => setPwdForm({ ...pwdForm, currentPassword: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 dark:border-[#1e3845] rounded-lg text-xs bg-white dark:bg-[#0d1b22] text-slate-950 dark:text-slate-100 focus:outline-hidden focus:ring-1 focus:ring-[#0e4a5c]"
            />
          </div>

          <div>
            <label htmlFor="header-new-password" className="block text-xs font-semibold text-slate-900 dark:text-slate-100 mb-1">
              New Password <span className="text-rose-500">*</span>
            </label>
            <input
              id="header-new-password"
              type="password"
              required
              minLength={8}
              maxLength={128}
              autoComplete="new-password"
              value={pwdForm.newPassword}
              onChange={(e) => setPwdForm({ ...pwdForm, newPassword: e.target.value })}
              placeholder="Min 8 chars, upper, lower, digit, symbol"
              className="block w-full px-3 py-2 border border-teal-200 dark:border-[#1e3845] rounded-lg text-xs bg-white dark:bg-[#0d1b22] text-slate-950 dark:text-slate-100 focus:outline-hidden focus:ring-1 focus:ring-[#0e4a5c]"
            />
          </div>

          <div>
            <label htmlFor="header-confirm-password" className="block text-xs font-semibold text-slate-900 dark:text-slate-100 mb-1">
              Confirm New Password <span className="text-rose-500">*</span>
            </label>
            <input
              id="header-confirm-password"
              type="password"
              required
              minLength={8}
              maxLength={128}
              autoComplete="new-password"
              value={pwdForm.confirmPassword}
              onChange={(e) => setPwdForm({ ...pwdForm, confirmPassword: e.target.value })}
              className="block w-full px-3 py-2 border border-teal-200 dark:border-[#1e3845] rounded-lg text-xs bg-white dark:bg-[#0d1b22] text-slate-950 dark:text-slate-100 focus:outline-hidden focus:ring-1 focus:ring-[#0e4a5c]"
            />
          </div>

          <div className="pt-3 border-t border-teal-100 dark:border-[#1e3845] flex justify-end gap-2">
            <button
              type="button"
              disabled={pwdSubmitting}
              onClick={() => setChangePwdOpen(false)}
              className="px-3 py-1.5 border border-teal-200 dark:border-[#1e3845] rounded-lg text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-[#162b36] cursor-pointer"
            >
              Close
            </button>
            <button
              type="submit"
              disabled={pwdSubmitting}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 transition shadow-xs cursor-pointer"
            >
              {pwdSubmitting ? 'Updating...' : 'Update Password'}
            </button>
          </div>
        </form>
      </Modal>
    </header>
  );
};
