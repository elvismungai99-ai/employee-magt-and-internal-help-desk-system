import React, { useState, useEffect } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { authApi } from '../api/authApi';
import { Alert } from '../components/Alert';
import { ThemeToggle } from '../components/ThemeToggle';
import { Eye, EyeOff, KeyRound, MailCheck } from 'lucide-react';

export const ForgotPasswordPage: React.FC = () => {
  const [searchParams] = useSearchParams();
  const initialToken = searchParams.get('token') || '';

  const [step, setStep] = useState<'REQUEST' | 'RESET'>(initialToken ? 'RESET' : 'REQUEST');
  const [email, setEmail] = useState('');
  const [token, setToken] = useState(initialToken);
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);

  const [isSubmitting, setIsSubmitting] = useState(false);
  const [banner, setBanner] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  useEffect(() => {
    const paramToken = searchParams.get('token');
    if (paramToken) {
      setToken(paramToken);
      setStep('RESET');
    }
  }, [searchParams]);

  const handleRequestReset = async (e: React.FormEvent) => {
    e.preventDefault();
    setBanner(null);
    setIsSubmitting(true);
    try {
      const msg = await authApi.forgotPassword(email.trim());
      setBanner({ type: 'success', message: msg });
      setStep('RESET');
    } catch (err: any) {
      setBanner({
        type: 'error',
        message: err.response?.data?.message || 'Failed to submit password reset request.',
      });
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleConfirmReset = async (e: React.FormEvent) => {
    e.preventDefault();
    setBanner(null);

    if (newPassword !== confirmPassword) {
      setBanner({ type: 'error', message: 'Passwords do not match.' });
      return;
    }

    setIsSubmitting(true);
    try {
      const msg = await authApi.resetPasswordWithToken(token.trim(), newPassword);
      setBanner({ type: 'success', message: msg });
      setNewPassword('');
      setConfirmPassword('');
      setToken('');
    } catch (err: any) {
      setBanner({
        type: 'error',
        message: err.response?.data?.message || 'Unable to reset password. Check that your token is valid and meets password complexity rules.',
      });
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen bg-[#f2f8f8] flex flex-col justify-center py-12 px-4 sm:px-6 lg:px-8 relative">
      <div className="absolute top-4 right-4 sm:top-6 sm:right-6">
        <ThemeToggle />
      </div>

      <div className="sm:mx-auto sm:w-full sm:max-w-md text-center">
        <Link to="/login" className="inline-flex items-center gap-2 mb-3 group">
          <div className="w-10 h-10 rounded-xl bg-[#0e4a5c] text-white flex items-center justify-center font-bold text-base tracking-tight shadow-xs group-hover:bg-[#083543] transition">
            EM
          </div>
        </Link>
        <h1 className="text-2xl font-bold text-[#0d2836] tracking-tight">
          {step === 'REQUEST' ? 'Forgot your password?' : 'Reset your password'}
        </h1>
        <p className="mt-1 text-xs text-slate-500">
          {step === 'REQUEST'
            ? 'Enter your work email to receive a 30-minute password reset link.'
            : 'Paste the reset token from your email and choose a strong new password.'}
        </p>
      </div>

      <div className="mt-6 sm:mx-auto sm:w-full sm:max-w-md">
        <div className="bg-white py-8 px-6 border border-teal-100 rounded-2xl sm:px-9 shadow-xs space-y-5">
          {banner && (
            <Alert
              type={banner.type}
              message={banner.message}
              onClose={() => setBanner(null)}
            />
          )}

          <div className="flex rounded-xl border border-teal-100 bg-[#f8fbfb] p-1 gap-1 text-xs font-semibold">
            <button
              type="button"
              onClick={() => setStep('REQUEST')}
              className={`flex-1 py-2 rounded-lg transition cursor-pointer flex items-center justify-center gap-1.5 ${
                step === 'REQUEST' ? 'bg-[#0e4a5c] text-white shadow-2xs' : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              <MailCheck className="h-3.5 w-3.5" />
              <span>Request Link</span>
            </button>
            <button
              type="button"
              onClick={() => setStep('RESET')}
              className={`flex-1 py-2 rounded-lg transition cursor-pointer flex items-center justify-center gap-1.5 ${
                step === 'RESET' ? 'bg-[#0e4a5c] text-white shadow-2xs' : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              <KeyRound className="h-3.5 w-3.5" />
              <span>Enter Reset Token</span>
            </button>
          </div>

          {step === 'REQUEST' ? (
            <form onSubmit={handleRequestReset} className="space-y-4">
              <div>
                <label htmlFor="forgot-email" className="block text-xs font-semibold text-slate-900 mb-1">
                  Work Email Address
                </label>
                <input
                  id="forgot-email"
                  type="email"
                  required
                  autoComplete="email"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="name@company.com"
                  className="block w-full px-3.5 py-2 border border-teal-200/90 rounded-lg text-sm text-slate-900 placeholder:text-slate-400 focus:outline-hidden focus:ring-2 focus:ring-[#0e4a5c] bg-white"
                />
              </div>

              <button
                type="submit"
                disabled={isSubmitting}
                className="w-full py-2.5 px-4 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-sm font-semibold shadow-xs disabled:opacity-50 transition cursor-pointer"
              >
                {isSubmitting ? 'Sending Instructions...' : 'Send Reset Instructions'}
              </button>
            </form>
          ) : (
            <form onSubmit={handleConfirmReset} className="space-y-4">
              <div>
                <label htmlFor="reset-token" className="block text-xs font-semibold text-slate-900 mb-1">
                  Reset Token
                </label>
                <input
                  id="reset-token"
                  type="text"
                  required
                  value={token}
                  onChange={(e) => setToken(e.target.value)}
                  placeholder="Paste reset token from email"
                  className="block w-full px-3.5 py-2 border border-teal-200/90 rounded-lg text-sm text-slate-900 font-mono placeholder:text-slate-400 focus:outline-hidden focus:ring-2 focus:ring-[#0e4a5c] bg-white"
                />
              </div>

              <div>
                <label htmlFor="reset-new-password" className="block text-xs font-semibold text-slate-900 mb-1">
                  New Password
                </label>
                <div className="relative">
                  <input
                    id="reset-new-password"
                    type={showPassword ? 'text' : 'password'}
                    required
                    minLength={8}
                    autoComplete="new-password"
                    value={newPassword}
                    onChange={(e) => setNewPassword(e.target.value)}
                    placeholder="Min 8 chars, upper, lower, digit, symbol"
                    className="block w-full px-3.5 pr-10 py-2 border border-teal-200/90 rounded-lg text-sm text-slate-900 placeholder:text-slate-400 focus:outline-hidden focus:ring-2 focus:ring-[#0e4a5c] bg-white"
                  />
                  <button
                    type="button"
                    onClick={() => setShowPassword(!showPassword)}
                    className="absolute inset-y-0 right-0 pr-3 flex items-center text-slate-400 hover:text-slate-600 cursor-pointer"
                    aria-label={showPassword ? 'Hide password' : 'Show password'}
                  >
                    {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                  </button>
                </div>
              </div>

              <div>
                <label htmlFor="reset-confirm-password" className="block text-xs font-semibold text-slate-900 mb-1">
                  Confirm New Password
                </label>
                <input
                  id="reset-confirm-password"
                  type={showPassword ? 'text' : 'password'}
                  required
                  minLength={8}
                  autoComplete="new-password"
                  value={confirmPassword}
                  onChange={(e) => setConfirmPassword(e.target.value)}
                  placeholder="Re-enter your new password"
                  className="block w-full px-3.5 py-2 border border-teal-200/90 rounded-lg text-sm text-slate-900 placeholder:text-slate-400 focus:outline-hidden focus:ring-2 focus:ring-[#0e4a5c] bg-white"
                />
              </div>

              <button
                type="submit"
                disabled={isSubmitting}
                className="w-full py-2.5 px-4 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-sm font-semibold shadow-xs disabled:opacity-50 transition cursor-pointer"
              >
                {isSubmitting ? 'Updating Password...' : 'Reset Password'}
              </button>
            </form>
          )}

          <div className="text-center text-xs text-slate-500 border-t border-teal-100 pt-4">
            Remembered your password?{' '}
            <Link to="/login" className="font-semibold text-[#0e4a5c] hover:underline">
              Back to Sign In
            </Link>
          </div>
        </div>
      </div>
    </div>
  );
};
