import React, { useState, useEffect } from 'react';
import { leaveApi } from '../api/leaveApi';
import { CompOffRequest, LeaveRequest } from '../types';
import { StatusBadge } from '../components/StatusBadge';
import { Modal } from '../components/Modal';
import { Alert } from '../components/Alert';
import { TableSkeleton } from '../components/Skeleton';
import { RefreshCw, Check, X, CalendarDays, FileText } from 'lucide-react';
import { formatDate, formatDateRange, formatDays } from '../utils/dateFormat';

export const ManagerApprovalsPage: React.FC = () => {
  const [pendingRequests, setPendingRequests] = useState<LeaveRequest[]>([]);
  const [pendingCompOffs, setPendingCompOffs] = useState<CompOffRequest[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);

  // Leave Decision Modal State
  const [decisionModal, setDecisionModal] = useState<{
    isOpen: boolean;
    type: 'approve' | 'reject';
    request: LeaveRequest | null;
  }>({
    isOpen: false,
    type: 'approve',
    request: null,
  });

  // Comp-Off Decision Modal State
  const [compOffModal, setCompOffModal] = useState<{
    isOpen: boolean;
    type: 'approve' | 'reject';
    claim: CompOffRequest | null;
  }>({
    isOpen: false,
    type: 'approve',
    claim: null,
  });

  const [comments, setComments] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [modalError, setModalError] = useState<string | null>(null);
  const [pageBanner, setPageBanner] = useState<{
    type: 'success' | 'warning' | 'error';
    message: string;
  } | null>(null);

  const loadPendingApprovals = async () => {
    setIsLoading(true);
    try {
      const [leaves, compOffs] = await Promise.all([
        leaveApi.getPendingApprovals(),
        leaveApi.getPendingCompOffRequests().catch(() => []),
      ]);
      setPendingRequests(leaves);
      setPendingCompOffs(Array.isArray(compOffs) ? compOffs : []);
    } catch (err: any) {
      setPageBanner({
        type: 'error',
        message: err.response?.data?.message || 'Failed to fetch pending approval requests.',
      });
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadPendingApprovals();
  }, []);

  const handleExportDepartmentIcs = async () => {
    try {
      await leaveApi.downloadDepartmentLeavesIcs();
      setPageBanner({
        type: 'success',
        message: 'Department team leave calendar (.ics) downloaded. Sync it to Google Calendar or Microsoft Outlook.',
      });
    } catch {
      setPageBanner({
        type: 'error',
        message: 'Failed to download department leave calendar.',
      });
    }
  };

  const openDecisionModal = (request: LeaveRequest, type: 'approve' | 'reject') => {
    setComments('');
    setModalError(null);
    setDecisionModal({ isOpen: true, type, request });
  };

  const openCompOffModal = (claim: CompOffRequest, type: 'approve' | 'reject') => {
    setComments('');
    setModalError(null);
    setCompOffModal({ isOpen: true, type, claim });
  };

  const handleCompOffDecisionSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!compOffModal.claim) return;

    setModalError(null);
    const trimmedComments = comments.trim();
    const isApprove = compOffModal.type === 'approve';

    if (!isApprove && !trimmedComments) {
      setModalError('A rejection reason is required.');
      return;
    }

    setIsSubmitting(true);
    try {
      if (isApprove) {
        await leaveApi.approveCompOff(compOffModal.claim.id, trimmedComments || undefined);
        setPageBanner({
          type: 'success',
          message: `Compensatory off claim for ${compOffModal.claim.employeeName} approved and credited.`,
        });
      } else {
        await leaveApi.rejectCompOff(compOffModal.claim.id, trimmedComments);
        setPageBanner({
          type: 'warning',
          message: `Compensatory off claim for ${compOffModal.claim.employeeName} has been rejected.`,
        });
      }
      setCompOffModal({ isOpen: false, type: 'approve', claim: null });
      await loadPendingApprovals();
    } catch (err: any) {
      setModalError(err.response?.data?.message || err.message || 'Operation failed. Please try again.');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleDecisionSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!decisionModal.request) return;

    setModalError(null);
    setIsSubmitting(true);

    const requestId = decisionModal.request.id;
    const isApprove = decisionModal.type === 'approve';
    const trimmedComments = comments.trim();

    if (!isApprove && !trimmedComments) {
      setModalError('A rejection reason is required.');
      setIsSubmitting(false);
      return;
    }

    try {
      if (isApprove) {
        await leaveApi.approveRequest(requestId, trimmedComments || undefined);
        setPageBanner({
          type: 'success',
          message: `Leave request for ${decisionModal.request.employeeName} approved successfully.`,
        });
      } else {
        await leaveApi.rejectRequest(requestId, trimmedComments);
        setPageBanner({
          type: 'warning',
          message: `Leave request for ${decisionModal.request.employeeName} has been rejected.`,
        });
      }

      setDecisionModal({ isOpen: false, type: 'approve', request: null });
      await loadPendingApprovals();
    } catch (err: any) {
      // Graceful HTTP 409 Conflict Handling
      if (err.response?.status === 409) {
        setModalError(
          'Conflict: This leave request has already been acted upon or was cancelled by the employee.'
        );
        // Refresh underlying list so manager doesn't see stale state
        await loadPendingApprovals();
      } else {
        setModalError(err.response?.data?.message || err.message || 'Operation failed. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-6">
      <div>
        <h1 className="text-2xl sm:text-3xl font-bold text-[#0d2836] dark:text-slate-100 tracking-tight">
          Manager Leave Approvals
        </h1>
        <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">
          Review, approve, or reject leave applications submitted by your reporting staff.
        </p>
      </div>

      {pageBanner && (
        <Alert
          type={pageBanner.type}
          message={pageBanner.message}
          onClose={() => setPageBanner(null)}
        />
      )}

      <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] overflow-hidden shadow-2xs">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-50 dark:border-[#1e3845] flex flex-col sm:flex-row sm:items-center justify-between gap-3 bg-[#fafcfb] dark:bg-[#0c1820]">
          <span className="font-bold text-[#0d2836] dark:text-slate-100 text-sm">
            Pending Approval Queue ({pendingRequests.length})
          </span>
          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              onClick={handleExportDepartmentIcs}
              className="inline-flex items-center gap-1.5 text-xs text-[#0e4a5c] dark:text-[#38bdf8] hover:text-[#083543] dark:hover:text-white font-bold transition cursor-pointer"
              title="Export department leave calendar (.ics)"
            >
              <CalendarDays className="h-3.5 w-3.5" />
              <span>Export Team Calendar (.ics)</span>
            </button>
            <button
              type="button"
              onClick={loadPendingApprovals}
              disabled={isLoading}
              className="inline-flex items-center gap-1.5 text-xs text-[#0e4a5c] dark:text-[#38bdf8] hover:text-[#083543] dark:hover:text-white font-bold transition disabled:opacity-50 cursor-pointer"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${isLoading ? 'animate-spin' : ''}`} />
              <span>{isLoading ? 'Refreshing...' : 'Refresh Queue'}</span>
            </button>
          </div>
        </div>

        {isLoading ? (
          <div className="p-6">
            <TableSkeleton rows={3} cols={4} />
          </div>
        ) : pendingRequests.length === 0 ? (
          <div className="p-12 text-center text-slate-500 dark:text-slate-400">
            <p className="font-bold text-[#0d2836] dark:text-slate-100 text-sm">No pending requests</p>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">Leave applications submitted by your reporting staff will appear here.</p>
          </div>
        ) : (
          <div className="divide-y divide-teal-50 dark:divide-[#1e3845]">
            {pendingRequests.map((req) => (
              <div
                key={req.id}
                className="p-6 hover:bg-[#f6faf8] dark:hover:bg-[#162b36] transition flex flex-col md:flex-row md:items-center justify-between gap-6"
              >
                <div className="space-y-2 min-w-0">
                  <div className="flex flex-wrap items-center gap-2 sm:gap-3">
                    <span className="font-bold text-base text-[#0d2836] dark:text-slate-100">
                      {req.employeeName}
                    </span>
                    <span className="text-xs text-slate-500 dark:text-slate-400 font-mono break-all">
                      ({req.employeeEmail})
                    </span>
                    <StatusBadge status={req.status} />
                  </div>

                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-600 dark:text-slate-300">
                    <span className="font-bold text-[#0e4a5c] dark:text-[#38bdf8] bg-[#e3f4f1] dark:bg-[rgba(14,74,92,0.4)] px-2.5 py-0.5 rounded border border-teal-200/70 dark:border-[#1e3845]">
                      {req.leaveTypeName}
                    </span>
                    <span className="font-medium text-slate-700 dark:text-slate-200">
                      {formatDateRange(req.startDate, req.endDate)} ({formatDays(req.totalDays)})
                    </span>
                    <span className="text-slate-400 dark:text-slate-500">
                      Submitted: {formatDate(req.createdAt, '')}
                    </span>
                  </div>

                  <div className="text-xs text-slate-700 dark:text-slate-200 bg-[#f8fbfb] dark:bg-[#0e1c24] p-3 rounded-xl border border-teal-100 dark:border-[#1e3845] max-w-2xl leading-relaxed">
                    <span className="font-bold text-xs text-[#0d2836] dark:text-slate-100 block mb-0.5">
                      Employee Justification:
                    </span>
                    {req.reason}
                  </div>

                  {(req.documentNumber || req.documentType || req.attachmentUrl) && (
                    <div className="flex flex-wrap items-center gap-2 pt-1">
                      {(req.documentNumber || req.documentType) && (
                        <span className="text-xs font-semibold text-teal-800 dark:text-teal-300 bg-teal-50 dark:bg-teal-950/40 border border-teal-200 dark:border-teal-800/60 px-2 py-0.5 rounded flex items-center gap-1">
                          <FileText className="h-3 w-3" />
                          <span>{req.documentType || 'Doc'}: {req.documentNumber} {req.medicalCertIssueDate ? `(Issued: ${formatDate(req.medicalCertIssueDate)})` : ''}</span>
                        </span>
                      )}
                      {req.attachmentUrl && req.attachmentUrl.startsWith('/api/leave/requests/attachments/') && (
                        <button
                          type="button"
                          onClick={() => leaveApi.downloadAttachment(req.attachmentUrl!)}
                          className="text-xs text-[#0e4a5c] dark:text-[#38bdf8] hover:underline font-bold cursor-pointer"
                        >
                          View Uploaded Document →
                        </button>
                      )}
                    </div>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-2.5 shrink-0">
                  <button
                    onClick={() => openDecisionModal(req, 'reject')}
                    className="inline-flex items-center gap-1 px-3.5 py-1.5 border border-rose-200 dark:border-rose-800/60 bg-white dark:bg-[#11222b] text-rose-700 dark:text-rose-300 hover:bg-rose-50 dark:hover:bg-rose-950/40 rounded-xl text-xs font-bold transition shadow-2xs"
                  >
                    <X className="h-3.5 w-3.5" />
                    <span>Reject</span>
                  </button>

                  <button
                    onClick={() => openDecisionModal(req, 'approve')}
                    className="inline-flex items-center gap-1 px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-xl text-xs font-bold transition shadow-xs"
                  >
                    <Check className="h-3.5 w-3.5" />
                    <span>Approve</span>
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Pending Compensatory Off Claims */}
      <div className="bg-white dark:bg-[#11222b] rounded-2xl border border-teal-100 dark:border-[#1e3845] overflow-hidden shadow-2xs">
        <div className="px-4 sm:px-6 py-4 border-b border-teal-50 dark:border-[#1e3845] flex items-center justify-between gap-3 bg-[#fafcfb] dark:bg-[#0c1820]">
          <span className="font-bold text-[#0d2836] dark:text-slate-100 text-sm">
            Pending Compensatory Off Claims ({pendingCompOffs.length})
          </span>
        </div>

        {isLoading ? (
          <div className="p-6">
            <TableSkeleton rows={2} cols={4} />
          </div>
        ) : pendingCompOffs.length === 0 ? (
          <div className="p-10 text-center text-slate-500 dark:text-slate-400">
            <p className="font-bold text-[#0d2836] dark:text-slate-100 text-sm">No pending comp-off claims</p>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">
              Overtime and weekend/holiday comp-off claims from your direct reports will appear here.
            </p>
          </div>
        ) : (
          <div className="divide-y divide-teal-50 dark:divide-[#1e3845]">
            {pendingCompOffs.map((claim) => (
              <div
                key={claim.id}
                className="p-5 sm:p-6 hover:bg-[#f6faf8] dark:hover:bg-[#162b36] transition flex flex-col md:flex-row md:items-center justify-between gap-4"
              >
                <div className="space-y-1.5 min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-bold text-base text-[#0d2836] dark:text-slate-100">
                      {claim.employeeName}
                    </span>
                    <span className="text-xs text-slate-500 dark:text-slate-400 font-mono break-all">
                      ({claim.employeeEmail})
                    </span>
                    <StatusBadge status={claim.status} />
                  </div>
                  <div className="flex flex-wrap items-center gap-3 text-xs text-slate-600 dark:text-slate-300">
                    <span className="font-bold text-[#0e4a5c] dark:text-[#38bdf8] bg-[#e3f4f1] dark:bg-[rgba(14,74,92,0.4)] px-2.5 py-0.5 rounded border border-teal-200/70 dark:border-[#1e3845]">
                      Worked: {formatDate(claim.workedDate)}
                    </span>
                    <span className="font-semibold text-[#0d2836] dark:text-slate-100">
                      {formatDays(claim.daysEarned)} requested
                    </span>
                  </div>
                  <p className="text-xs text-slate-700 dark:text-slate-200 bg-[#f8fbfb] dark:bg-[#0e1c24] p-2.5 rounded-xl border border-teal-100 dark:border-[#1e3845] max-w-2xl">
                    {claim.reason}
                  </p>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 shrink-0">
                  <button
                    type="button"
                    onClick={() => openCompOffModal(claim, 'reject')}
                    className="inline-flex items-center gap-1 px-3.5 py-1.5 border border-rose-200 dark:border-rose-800/60 bg-white dark:bg-[#11222b] text-rose-700 dark:text-rose-300 hover:bg-rose-50 dark:hover:bg-rose-950/40 rounded-xl text-xs font-bold transition shadow-2xs cursor-pointer"
                  >
                    <X className="h-3.5 w-3.5" />
                    <span>Reject</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => openCompOffModal(claim, 'approve')}
                    className="inline-flex items-center gap-1 px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-xl text-xs font-bold transition shadow-xs cursor-pointer"
                  >
                    <Check className="h-3.5 w-3.5" />
                    <span>Approve</span>
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Decision Modal */}
      <Modal
        isOpen={decisionModal.isOpen}
        onClose={() => setDecisionModal({ isOpen: false, type: 'approve', request: null })}
        title={decisionModal.type === 'approve' ? 'Approve Leave Request' : 'Reject Leave Request'}
        maxWidth="md"
      >
        {modalError && (
          <Alert
            type="error"
            message={modalError}
            className="mb-4"
            onClose={() => setModalError(null)}
          />
        )}

        <form onSubmit={handleDecisionSubmit} className="space-y-4">
          <div className="text-xs text-slate-600 dark:text-slate-300 leading-relaxed">
            You are about to{' '}
            <strong className={decisionModal.type === 'approve' ? 'text-emerald-700 dark:text-emerald-400' : 'text-rose-700 dark:text-rose-400'}>
              {decisionModal.type.toUpperCase()}
            </strong>{' '}
            the request for <strong className="text-[#0d2836] dark:text-slate-100">{decisionModal.request?.employeeName}</strong> for{' '}
            <strong className="text-[#0d2836] dark:text-slate-100">{formatDays(decisionModal.request?.totalDays)}</strong> ({formatDateRange(decisionModal.request?.startDate, decisionModal.request?.endDate)}).
          </div>

          <div>
            <label htmlFor="approval-decision-comments" className="block text-xs font-bold text-[#0d2836] dark:text-slate-100 mb-1">
              Comments / Notes {decisionModal.type === 'reject' && <span className="text-rose-500">*</span>}
            </label>
            <textarea
              id="approval-decision-comments"
              rows={3}
              required={decisionModal.type === 'reject'}
              value={comments}
              onChange={(e) => setComments(e.target.value)}
              placeholder={
                decisionModal.type === 'approve'
                  ? 'Optional approval comments...'
                  : 'Please state the reason for rejecting this leave request...'
              }
              className="block w-full px-3 py-2 border border-teal-200 dark:border-[#1e3845] rounded-xl text-xs focus:ring-1 focus:ring-[#0e4a5c] dark:focus:ring-[#38bdf8] focus:border-[#0e4a5c] dark:focus:border-[#38bdf8] bg-white dark:bg-[#0d1b22] text-[#0d2836] dark:text-slate-100 placeholder-slate-400 dark:placeholder-slate-500"
            />
          </div>

          <div className="pt-4 border-t border-teal-100 dark:border-[#1e3845] flex items-center justify-end gap-3">
            <button
              type="button"
              onClick={() => setDecisionModal({ isOpen: false, type: 'approve', request: null })}
              className="px-4 py-2 border border-teal-200 dark:border-[#1e3845] rounded-xl text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] transition"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSubmitting}
              className={`px-5 py-2 text-white rounded-xl text-xs font-bold shadow-xs disabled:opacity-50 transition ${
                decisionModal.type === 'approve'
                  ? 'bg-[#0e4a5c] hover:bg-[#083543]'
                  : 'bg-rose-600 hover:bg-rose-700'
              }`}
            >
              {isSubmitting
                ? 'Processing...'
                : decisionModal.type === 'approve'
                ? 'Confirm Approval'
                : 'Confirm Rejection'}
            </button>
          </div>
        </form>
      </Modal>

      {/* Comp-Off Decision Modal */}
      <Modal
        isOpen={compOffModal.isOpen}
        onClose={() => setCompOffModal({ isOpen: false, type: 'approve', claim: null })}
        title={compOffModal.type === 'approve' ? 'Approve Compensatory Off Claim' : 'Reject Compensatory Off Claim'}
        maxWidth="md"
      >
        {modalError && (
          <Alert
            type="error"
            message={modalError}
            className="mb-4"
            onClose={() => setModalError(null)}
          />
        )}

        <form onSubmit={handleCompOffDecisionSubmit} className="space-y-4">
          <div className="text-xs text-slate-600 dark:text-slate-300 leading-relaxed">
            You are about to{' '}
            <strong className={compOffModal.type === 'approve' ? 'text-emerald-700 dark:text-emerald-400' : 'text-rose-700 dark:text-rose-400'}>
              {compOffModal.type.toUpperCase()}
            </strong>{' '}
            the comp-off claim for <strong className="text-[#0d2836] dark:text-slate-100">{compOffModal.claim?.employeeName}</strong> ({formatDays(compOffModal.claim?.daysEarned)} for {formatDate(compOffModal.claim?.workedDate)}).
          </div>

          <div>
            <label htmlFor="compoff-approval-comments" className="block text-xs font-bold text-[#0d2836] dark:text-slate-100 mb-1">
              Comments / Reason {compOffModal.type === 'reject' && <span className="text-rose-500">*</span>}
            </label>
            <textarea
              id="compoff-approval-comments"
              rows={3}
              required={compOffModal.type === 'reject'}
              value={comments}
              onChange={(e) => setComments(e.target.value)}
              placeholder={
                compOffModal.type === 'approve'
                  ? 'Optional approval notes...'
                  : 'Provide a clear reason for rejecting this comp-off claim...'
              }
              className="block w-full px-3 py-2 border border-teal-200 dark:border-[#1e3845] rounded-xl text-xs bg-white dark:bg-[#0d1b22] text-[#0d2836] dark:text-slate-100 placeholder-slate-400 dark:placeholder-slate-500"
            />
          </div>

          <div className="pt-4 border-t border-teal-100 dark:border-[#1e3845] flex items-center justify-end gap-3">
            <button
              type="button"
              onClick={() => setCompOffModal({ isOpen: false, type: 'approve', claim: null })}
              className="px-4 py-2 border border-teal-200 dark:border-[#1e3845] rounded-xl text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-[#f0f9f8] dark:hover:bg-[#162b36] transition cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSubmitting}
              className={`px-5 py-2 text-white rounded-xl text-xs font-bold shadow-xs disabled:opacity-50 transition cursor-pointer ${
                compOffModal.type === 'approve'
                  ? 'bg-[#0e4a5c] hover:bg-[#083543]'
                  : 'bg-rose-600 hover:bg-rose-700'
              }`}
            >
              {isSubmitting
                ? 'Processing...'
                : compOffModal.type === 'approve'
                ? 'Confirm Approval'
                : 'Confirm Rejection'}
            </button>
          </div>
        </form>
      </Modal>
    </div>
  );
};
