import React, { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  CalendarDays,
  CheckCircle2,
  ClipboardCheck,
  Headphones,
  LifeBuoy,
  RefreshCw,
  ShieldAlert,
  Ticket as TicketIcon,
  Users,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { leaveApi } from '../api/leaveApi';
import { helpdeskApi } from '../api/helpdeskApi';
import { adminApi } from '../api/adminApi';
import {
  CompOffRequest,
  LeaveBalance,
  LeaveEncashmentRequest,
  LeaveRequest,
  Ticket,
  UserProfile,
} from '../types';
import { StatusBadge } from '../components/StatusBadge';
import { Alert } from '../components/Alert';
import { formatDate, formatDateRange, formatDays } from '../utils/dateFormat';

export const DashboardPage: React.FC = () => {
  const { user, roles, hasRole, hasAnyRole } = useAuth();
  const currentYear = new Date().getFullYear();

  const [balances, setBalances] = useState<LeaveBalance[]>([]);
  const [myRequests, setMyRequests] = useState<LeaveRequest[]>([]);
  const [myTickets, setMyTickets] = useState<Ticket[]>([]);
  const [pendingApprovals, setPendingApprovals] = useState<LeaveRequest[]>([]);
  const [queueTickets, setQueueTickets] = useState<Ticket[]>([]);
  const [pendingRegistrations, setPendingRegistrations] = useState<UserProfile[]>([]);
  const [pendingCompOffs, setPendingCompOffs] = useState<CompOffRequest[]>([]);
  const [pendingEncashments, setPendingEncashments] = useState<LeaveEncashmentRequest[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<string | null>(null);

  const isManagerOrHr = hasAnyRole(['LINE_MANAGER', 'HR_ADMIN']);
  const isAgentOrHr = hasAnyRole(['SUPPORT_AGENT', 'HR_ADMIN']);
  const isHrAdmin = hasRole('HR_ADMIN');

  const loadDashboard = async () => {
    setIsLoading(true);
    setLoadError(null);
    try {
      const [balRes, reqRes, ticketRes, approvalsRes, queueRes, regRes, compRes, encashRes] =
        await Promise.all([
          leaveApi.getMyBalances(currentYear).catch(() => []),
          leaveApi.getMyRequests().catch(() => []),
          helpdeskApi.getMyTickets().catch(() => []),
          isManagerOrHr ? leaveApi.getPendingApprovals().catch(() => []) : Promise.resolve([]),
          isAgentOrHr ? helpdeskApi.getQueueTickets().catch(() => []) : Promise.resolve([]),
          isHrAdmin ? adminApi.getPendingApprovals().catch(() => []) : Promise.resolve([]),
          isHrAdmin ? leaveApi.getPendingCompOffRequests().catch(() => []) : Promise.resolve([]),
          isHrAdmin ? leaveApi.getPendingEncashmentRequests().catch(() => []) : Promise.resolve([]),
        ]);

      setBalances(Array.isArray(balRes) ? balRes : []);
      setMyRequests(Array.isArray(reqRes) ? reqRes : []);
      setMyTickets(Array.isArray(ticketRes) ? ticketRes : []);
      setPendingApprovals(Array.isArray(approvalsRes) ? approvalsRes : []);
      setQueueTickets(Array.isArray(queueRes) ? queueRes : []);
      setPendingRegistrations(Array.isArray(regRes) ? regRes : []);
      setPendingCompOffs(Array.isArray(compRes) ? compRes : []);
      setPendingEncashments(Array.isArray(encashRes) ? encashRes : []);
    } catch (err: any) {
      setLoadError(err?.response?.data?.message || 'Unable to load your workspace data.');
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadDashboard();
  }, [user?.id, roles.join(',')]);

  const annualBalance = useMemo(() => {
    return (
      balances.find((b) => b.leaveTypeCode?.toUpperCase() === 'ANNUAL') ||
      balances.find((b) => b.leaveTypeName?.toLowerCase().includes('annual')) ||
      balances[0] ||
      null
    );
  }, [balances]);

  const pendingMyLeaves = useMemo(
    () => myRequests.filter((r) => r.status === 'PENDING' || r.status === 'SUBMITTED'),
    [myRequests]
  );

  const upcomingApprovedLeave = useMemo(() => {
    const todayStr = new Date().toISOString().slice(0, 10);
    return myRequests.find((r) => r.status === 'APPROVED' && r.endDate >= todayStr) || null;
  }, [myRequests]);

  const openMyTickets = useMemo(
    () => myTickets.filter((t) => t.status !== 'RESOLVED' && t.status !== 'CLOSED'),
    [myTickets]
  );

  const ticketsNeedingMyAction = useMemo(
    () => myTickets.filter((t) => t.status === 'PENDING_USER' || t.status === 'RESOLVED'),
    [myTickets]
  );

  const activeQueueTickets = useMemo(
    () => queueTickets.filter((t) => t.status !== 'RESOLVED' && t.status !== 'CLOSED'),
    [queueTickets]
  );

  const roleSummary = useMemo(() => {
    if (hasRole('HR_ADMIN')) return 'HR Administrator';
    if (hasRole('LINE_MANAGER')) return 'Line Manager';
    if (hasRole('SUPPORT_AGENT')) return 'Support Agent';
    return 'Employee';
  }, [roles]);

  interface TodoItem {
    id: string;
    title: string;
    detail: string;
    link: string;
    cta: string;
    tone: 'amber' | 'teal' | 'rose';
  }

  const roleTodos = useMemo<TodoItem[]>(() => {
    const items: TodoItem[] = [];

    if (isManagerOrHr && pendingApprovals.length > 0) {
      items.push({
        id: 'mgr-approvals',
        title: `${pendingApprovals.length} leave request${pendingApprovals.length === 1 ? '' : 's'} awaiting your review`,
        detail: `${pendingApprovals[0]?.employeeName || 'Team member'} requested ${formatDays(pendingApprovals[0]?.totalDays)} (${formatDateRange(pendingApprovals[0]?.startDate, pendingApprovals[0]?.endDate)}).`,
        link: '/approvals',
        cta: 'Review approvals',
        tone: 'amber',
      });
    }

    if (isAgentOrHr && activeQueueTickets.length > 0) {
      const unassignedCount = activeQueueTickets.filter((t) => !t.assignedAgentId && !t.assigneeId).length;
      items.push({
        id: 'agent-queue',
        title: `${activeQueueTickets.length} active ticket${activeQueueTickets.length === 1 ? '' : 's'} in your queues`,
        detail: unassignedCount > 0 ? `${unassignedCount} unassigned awaiting triage.` : 'Monitor active SLA deadlines and replies.',
        link: '/agent-queue',
        cta: 'Open agent queue',
        tone: unassignedCount > 0 ? 'rose' : 'teal',
      });
    }

    if (isHrAdmin) {
      const hrQueueCount = pendingRegistrations.length + pendingCompOffs.length + pendingEncashments.length;
      if (hrQueueCount > 0) {
        items.push({
          id: 'hr-admin-tasks',
          title: `${hrQueueCount} HR administration item${hrQueueCount === 1 ? '' : 's'} pending`,
          detail: `${pendingRegistrations.length} registrations, ${pendingCompOffs.length} comp-off claims, ${pendingEncashments.length} encashments.`,
          link: '/admin',
          cta: 'Open admin console',
          tone: 'amber',
        });
      }
    }

    if (ticketsNeedingMyAction.length > 0) {
      const first = ticketsNeedingMyAction[0];
      items.push({
        id: 'my-ticket-action',
        title: `${ticketsNeedingMyAction.length} support ticket${ticketsNeedingMyAction.length === 1 ? '' : 's'} need your attention`,
        detail:
          first.status === 'PENDING_USER'
            ? `${first.ticketNumber} is waiting for your reply.`
            : `${first.ticketNumber} was resolved — confirm closure or rate support.`,
        link: '/helpdesk',
        cta: 'View my tickets',
        tone: 'teal',
      });
    }

    if (pendingMyLeaves.length > 0) {
      const latestPending = pendingMyLeaves[0];
      items.push({
        id: 'my-pending-leave',
        title: `${pendingMyLeaves.length} leave application${pendingMyLeaves.length === 1 ? '' : 's'} pending approval`,
        detail: `${latestPending.leaveTypeName || 'Leave'} (${formatDateRange(latestPending.startDate, latestPending.endDate)})`,
        link: '/leave',
        cta: 'View leave portal',
        tone: 'teal',
      });
    }

    return items;
  }, [
    isManagerOrHr,
    isAgentOrHr,
    isHrAdmin,
    pendingApprovals,
    activeQueueTickets,
    pendingRegistrations,
    pendingCompOffs,
    pendingEncashments,
    ticketsNeedingMyAction,
    pendingMyLeaves,
  ]);

  return (
    <div className="max-w-7xl mx-auto space-y-6 pb-10">
      {/* Header Summary Bar */}
      <section className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] p-5 sm:p-6 shadow-2xs">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2 mb-1">
              <span className="inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-bold bg-[#e3f4f1] text-[#0e4a5c] border border-teal-200/80">
                {roleSummary}
              </span>
              {user?.department?.name && (
                <span className="text-xs font-medium text-slate-500">
                  {user.department.name}
                </span>
              )}
            </div>
            <h1 className="text-2xl sm:text-3xl font-bold text-[#0d2836] dark:text-slate-100 tracking-tight truncate">
              Welcome back, {user?.firstName || user?.fullName || 'Colleague'}
            </h1>
            <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">
              Your live balances, pending requests, open support tickets, and role actions for {currentYear}.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5 shrink-0">
            <button
              type="button"
              onClick={loadDashboard}
              disabled={isLoading}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 border border-teal-200 bg-white hover:bg-[#f0f9f8] text-slate-800 rounded-xl text-xs font-bold transition shadow-2xs disabled:opacity-60 cursor-pointer"
            >
              <RefreshCw className={`h-3.5 w-3.5 text-[#0e4a5c] ${isLoading ? 'animate-spin' : ''}`} />
              <span>{isLoading ? 'Refreshing...' : 'Refresh'}</span>
            </button>
            <Link
              to="/leave"
              className="inline-flex items-center gap-1.5 px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-xl text-xs font-bold shadow-xs transition"
            >
              <CalendarDays className="h-3.5 w-3.5" />
              <span>Request Leave</span>
            </Link>
            <Link
              to="/helpdesk"
              className="inline-flex items-center gap-1.5 px-4 py-2 bg-white border border-teal-200 text-[#0e4a5c] hover:bg-[#f0f9f8] rounded-xl text-xs font-bold shadow-2xs transition"
            >
              <LifeBuoy className="h-3.5 w-3.5" />
              <span>Open Ticket</span>
            </Link>
          </div>
        </div>
      </section>

      {loadError && (
        <Alert type="error" message={loadError} onClose={() => setLoadError(null)} />
      )}

      {/* Live Metrics Row */}
      <section className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
        <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] p-5 shadow-2xs flex flex-col justify-between">
          <div>
            <span className="text-xs font-bold uppercase tracking-wider text-slate-500 block">
              {annualBalance?.leaveTypeName || 'Annual Leave'} ({currentYear})
            </span>
            <div className="text-3xl font-extrabold text-[#0e4a5c] mt-2">
              {isLoading ? '...' : formatDays(annualBalance?.availableDays ?? 0)}
            </div>
            <p className="text-xs text-slate-500 mt-1">
              {annualBalance
                ? `Used: ${formatDays(annualBalance.usedDays)} · Pending: ${formatDays(annualBalance.pendingDays)}`
                : 'No annual balance record yet'}
            </p>
          </div>
          <Link to="/leave" className="mt-3 text-xs font-bold text-[#0e4a5c] hover:underline inline-block">
            Open Leave Portal →
          </Link>
        </div>

        <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] p-5 shadow-2xs flex flex-col justify-between">
          <div>
            <span className="text-xs font-bold uppercase tracking-wider text-slate-500 block">
              My Leave Requests
            </span>
            <div className="text-3xl font-extrabold text-[#0d2836] dark:text-slate-100 mt-2">
              {isLoading ? '...' : pendingMyLeaves.length}
              <span className="text-sm font-semibold text-slate-500 ml-1.5">pending</span>
            </div>
            <p className="text-xs text-slate-500 mt-1 truncate">
              {upcomingApprovedLeave
                ? `Next approved: ${formatDateRange(upcomingApprovedLeave.startDate, upcomingApprovedLeave.endDate)}`
                : `${myRequests.length} total request${myRequests.length === 1 ? '' : 's'} submitted`}
            </p>
          </div>
          <Link to="/leave" className="mt-3 text-xs font-bold text-[#0e4a5c] hover:underline inline-block">
            Track My Requests →
          </Link>
        </div>

        <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] p-5 shadow-2xs flex flex-col justify-between">
          <div>
            <span className="text-xs font-bold uppercase tracking-wider text-slate-500 block">
              My Support Tickets
            </span>
            <div className="text-3xl font-extrabold text-[#0d2836] dark:text-slate-100 mt-2">
              {isLoading ? '...' : openMyTickets.length}
              <span className="text-sm font-semibold text-slate-500 ml-1.5">open</span>
            </div>
            <p className="text-xs text-slate-500 mt-1 truncate">
              {myTickets[0]
                ? `Latest: ${myTickets[0].ticketNumber} (${myTickets[0].status.replace(/_/g, ' ')})`
                : 'No support tickets raised yet'}
            </p>
          </div>
          <Link to="/helpdesk" className="mt-3 text-xs font-bold text-[#0e4a5c] hover:underline inline-block">
            Go to Help Desk →
          </Link>
        </div>

        <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] p-5 shadow-2xs flex flex-col justify-between">
          {isManagerOrHr ? (
            <>
              <div>
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500 block">
                  Team Approvals Due
                </span>
                <div className="text-3xl font-extrabold text-amber-700 mt-2">
                  {isLoading ? '...' : pendingApprovals.length}
                </div>
                <p className="text-xs text-slate-500 mt-1">
                  {pendingApprovals.length > 0
                    ? 'Leave requests awaiting your decision'
                    : 'All direct report requests reviewed'}
                </p>
              </div>
              <Link to="/approvals" className="mt-3 text-xs font-bold text-[#0e4a5c] hover:underline inline-block">
                Review Approvals →
              </Link>
            </>
          ) : isAgentOrHr ? (
            <>
              <div>
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500 block">
                  Assigned Queue Load
                </span>
                <div className="text-3xl font-extrabold text-[#0e4a5c] mt-2">
                  {isLoading ? '...' : activeQueueTickets.length}
                </div>
                <p className="text-xs text-slate-500 mt-1">
                  Active tickets across your queues
                </p>
              </div>
              <Link to="/agent-queue" className="mt-3 text-xs font-bold text-[#0e4a5c] hover:underline inline-block">
                Open Agent Queue →
              </Link>
            </>
          ) : (
            <>
              <div>
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500 block">
                  Leave Types Tracked
                </span>
                <div className="text-3xl font-extrabold text-[#0d2836] dark:text-slate-100 mt-2">
                  {isLoading ? '...' : balances.length}
                </div>
                <p className="text-xs text-slate-500 mt-1">
                  Active statutory categories for {currentYear}
                </p>
              </div>
              <Link to="/leave" className="mt-3 text-xs font-bold text-[#0e4a5c] hover:underline inline-block">
                View All Balances →
              </Link>
            </>
          )}
        </div>
      </section>

      {/* Role To-Dos Section */}
      <section className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] p-5 sm:p-6 shadow-2xs space-y-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <ClipboardCheck className="h-5 w-5 text-[#0e4a5c]" />
            <h2 className="text-base font-bold text-[#0d2836] dark:text-slate-100">
              Action Items for Your Role
            </h2>
          </div>
          <span className="text-xs font-semibold text-slate-500">
            {roleTodos.length} {roleTodos.length === 1 ? 'item' : 'items'}
          </span>
        </div>

        {isLoading ? (
          <p className="text-xs text-slate-500">Loading your current action items...</p>
        ) : roleTodos.length === 0 ? (
          <div className="rounded-xl border border-teal-100 bg-[#f8fbfb] p-4 flex items-center gap-3 text-xs text-slate-600">
            <CheckCircle2 className="h-5 w-5 text-emerald-600 shrink-0" />
            <span>You are all caught up. No pending approvals, overdue replies, or urgent tasks right now.</span>
          </div>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            {roleTodos.map((item) => (
              <div
                key={item.id}
                className={`rounded-xl border p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-3 ${
                  item.tone === 'rose'
                    ? 'bg-rose-50/70 border-rose-200'
                    : item.tone === 'amber'
                    ? 'bg-amber-50/70 border-amber-200'
                    : 'bg-[#f8fbfb] border-teal-100'
                }`}
              >
                <div className="min-w-0 space-y-1">
                  <div className="font-bold text-xs text-[#0d2836]">{item.title}</div>
                  <p className="text-xs text-slate-600">{item.detail}</p>
                </div>
                <Link
                  to={item.link}
                  className="px-3 py-1.5 rounded-lg bg-[#0e4a5c] hover:bg-[#083543] text-white text-xs font-bold shrink-0 text-center transition"
                >
                  {item.cta}
                </Link>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Recent Activity: Live Leave Requests & Tickets */}
      <section className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        {/* Recent Leave Requests */}
        <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] overflow-hidden shadow-2xs">
          <div className="px-5 py-4 border-b border-teal-50 flex items-center justify-between gap-2 bg-[#fafcfb]">
            <div className="flex items-center gap-2">
              <CalendarDays className="h-4 w-4 text-[#0e4a5c]" />
              <h2 className="text-sm font-bold text-[#0d2836]">Recent Leave Requests</h2>
            </div>
            <Link to="/leave" className="text-xs font-bold text-[#0e4a5c] hover:underline">
              View all →
            </Link>
          </div>
          {myRequests.length === 0 ? (
            <div className="p-6 text-center text-xs text-slate-500">
              No leave applications submitted yet.
            </div>
          ) : (
            <div className="divide-y divide-teal-50">
              {myRequests.slice(0, 4).map((req) => (
                <div key={req.id} className="p-4 flex flex-wrap items-center justify-between gap-2 text-xs">
                  <div className="min-w-0">
                    <div className="font-bold text-[#0d2836] truncate">
                      {req.leaveTypeName || req.leaveTypeCode || 'Leave'} · {formatDays(req.totalDays)}
                    </div>
                    <div className="text-slate-500 mt-0.5">
                      {formatDateRange(req.startDate, req.endDate)}
                    </div>
                  </div>
                  <StatusBadge status={req.status} />
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Recent Support Tickets */}
        <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] overflow-hidden shadow-2xs">
          <div className="px-5 py-4 border-b border-teal-50 flex items-center justify-between gap-2 bg-[#fafcfb]">
            <div className="flex items-center gap-2">
              <TicketIcon className="h-4 w-4 text-[#0e4a5c]" />
              <h2 className="text-sm font-bold text-[#0d2836]">Recent Support Tickets</h2>
            </div>
            <Link to="/helpdesk" className="text-xs font-bold text-[#0e4a5c] hover:underline">
              View all →
            </Link>
          </div>
          {myTickets.length === 0 ? (
            <div className="p-6 text-center text-xs text-slate-500">
              No support tickets opened yet.
            </div>
          ) : (
            <div className="divide-y divide-teal-50">
              {myTickets.slice(0, 4).map((t) => (
                <div key={t.id} className="p-4 flex flex-wrap items-center justify-between gap-2 text-xs">
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2 flex-wrap">
                      <span className="font-mono font-bold text-[#0e4a5c]">{t.ticketNumber}</span>
                      <span className="font-bold text-[#0d2836] truncate">{t.title}</span>
                    </div>
                    <div className="text-slate-500 mt-0.5">
                      Created {formatDate(t.createdAt)} · {t.queueName || t.categoryName || 'Support'}
                    </div>
                  </div>
                  <StatusBadge status={t.status} />
                </div>
              ))}
            </div>
          )}
        </div>
      </section>

      {/* Role Shortcuts for Agents & HR Admin */}
      {(isAgentOrHr || isHrAdmin) && (
        <section className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
          {isManagerOrHr && (
            <Link
              to="/approvals"
              className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs hover:border-teal-300 transition flex items-center gap-3"
            >
              <div className="h-10 w-10 rounded-xl bg-[#e3f4f1] text-[#0e4a5c] flex items-center justify-center shrink-0">
                <Users className="h-5 w-5" />
              </div>
              <div className="min-w-0">
                <div className="text-xs font-bold text-[#0d2836]">Manager Approvals</div>
                <div className="text-xs text-slate-500">{pendingApprovals.length} pending review</div>
              </div>
            </Link>
          )}
          {isAgentOrHr && (
            <Link
              to="/agent-queue"
              className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs hover:border-teal-300 transition flex items-center gap-3"
            >
              <div className="h-10 w-10 rounded-xl bg-[#e3f4f1] text-[#0e4a5c] flex items-center justify-center shrink-0">
                <Headphones className="h-5 w-5" />
              </div>
              <div className="min-w-0">
                <div className="text-xs font-bold text-[#0d2836]">Support Agent Queue</div>
                <div className="text-xs text-slate-500">{activeQueueTickets.length} active ticket{activeQueueTickets.length === 1 ? '' : 's'}</div>
              </div>
            </Link>
          )}
          {isHrAdmin && (
            <Link
              to="/admin"
              className="bg-white rounded-2xl border border-teal-100 p-4 shadow-2xs hover:border-teal-300 transition flex items-center gap-3"
            >
              <div className="h-10 w-10 rounded-xl bg-[#e3f4f1] text-[#0e4a5c] flex items-center justify-center shrink-0">
                <ShieldAlert className="h-5 w-5" />
              </div>
              <div className="min-w-0">
                <div className="text-xs font-bold text-[#0d2836]">System Administration</div>
                <div className="text-xs text-slate-500">
                  {pendingRegistrations.length} registration{pendingRegistrations.length === 1 ? '' : 's'} awaiting approval
                </div>
              </div>
            </Link>
          )}
        </section>
      )}
    </div>
  );
};
