import React, { useState, useEffect } from 'react';
import { useNavigate, Link } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { authApi } from '../api/authApi';
import { getApiErrorMessage } from '../api/client';
import { Department } from '../types';
import { Alert } from '../components/Alert';
import { Eye, EyeOff, ShieldCheck } from 'lucide-react';
import { ThemeToggle } from '../components/ThemeToggle';

export const RegisterPage: React.FC = () => {
  const { register } = useAuth();
  const navigate = useNavigate();

  const [formData, setFormData] = useState({
    firstName: '',
    lastName: '',
    email: '',
    password: '',
    phone: '',
    jobTitle: '',
    gender: '',
    departmentId: '',
    role: 'EMPLOYEE',
  });

  const [rememberMe, setRememberMe] = useState(true);
  const [showPassword, setShowPassword] = useState(false);
  const [departments, setDepartments] = useState<Department[]>([]);
  const [isInitialSetup, setIsInitialSetup] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isSuccess, setIsSuccess] = useState(false);
  const [registeredStatus, setRegisteredStatus] = useState<string>('PENDING_APPROVAL');
  const [registeredRole, setRegisteredRole] = useState<string>('EMPLOYEE');

  useEffect(() => {
    const loadSetupData = async () => {
      const [depsRes, bootstrapRes] = await Promise.allSettled([
        authApi.getDepartments(),
        authApi.getBootstrapStatus(),
      ]);

      const requiresAdmin =
        bootstrapRes.status === 'fulfilled' && Boolean(bootstrapRes.value?.requiresInitialAdmin);
      setIsInitialSetup(requiresAdmin);

      if (depsRes.status === 'fulfilled') {
        const deps = depsRes.value;
        setDepartments(deps);
        if (deps.length > 0) {
          const hrDept = requiresAdmin ? deps.find((d) => d.code?.toUpperCase() === 'HR') : undefined;
          setFormData((prev) => ({
            ...prev,
            departmentId: hrDept?.id || deps[0].id,
            role: requiresAdmin ? 'HR_ADMIN' : prev.role,
          }));
        }
      } else {
        console.warn('Could not load departments dynamically', depsRes.reason);
      }
    };
    loadSetupData();
  }, []);

  const handleChange = (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => {
    const { name, value } = e.target;
    setFormData((prev) => ({ ...prev, [name]: value }));
  };

  const roleOptions = [
    {
      id: 'EMPLOYEE',
      name: 'Standard Employee',
      desc: 'Submit leave applications and raise help desk requests',
    },
    {
      id: 'LINE_MANAGER',
      name: 'Line Manager',
      desc: 'Manage direct reports and approve leave requests',
    },
    {
      id: 'SUPPORT_AGENT',
      name: 'Support Agent',
      desc: 'Triage ticket queues, claim and resolve technical incidents',
    },
  ];

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setIsSubmitting(true);

    try {
      // Purge any legacy credentials in localStorage
      localStorage.removeItem('remembered_credentials');

      const regRes = await register({
        firstName: formData.firstName,
        lastName: formData.lastName,
        email: formData.email,
        password: formData.password,
        phone: formData.phone || undefined,
        jobTitle: formData.jobTitle || undefined,
        gender: formData.gender || undefined,
        departmentId: formData.departmentId || undefined,
        role: formData.role,
      }, rememberMe);

      setRegisteredStatus(regRes?.data?.status || 'PENDING_APPROVAL');
      setRegisteredRole(regRes?.data?.assignedRole || formData.role);
      setIsSuccess(true);
    } catch (err: any) {
      const msg = getApiErrorMessage(err, 'Registration failed. Please review your details.');
      setError(msg);
    } finally {
      setIsSubmitting(false);
    }
  };

  if (isSuccess) {
    const isActiveImmediately = registeredStatus.toUpperCase() === 'ACTIVE';
    return (
      <div className="min-h-screen bg-[#f2f8f8] flex flex-col justify-center py-12 sm:px-6 lg:px-8">
        <div className="sm:mx-auto sm:w-full sm:max-w-md">
          <div className="bg-white py-8 px-6 rounded-2xl sm:px-9 border border-teal-100 text-center space-y-5 shadow-xs">
            <div className="w-12 h-12 bg-teal-50 text-[#0e4a5c] rounded-xl border border-teal-200 flex items-center justify-center mx-auto text-lg font-bold shadow-2xs">
              &check;
            </div>

            <div className="space-y-1.5">
              <h2 className="text-xl font-bold text-[#0d2836]">
                {isActiveImmediately ? 'Account Ready' : 'Registration Submitted'}
              </h2>
              <p className="text-sm text-slate-600">
                Your account for <strong className="text-[#0d2836]">{formData.firstName} {formData.lastName}</strong> has been registered.
              </p>
            </div>

            {isActiveImmediately ? (
              <div className="p-4 bg-emerald-50/70 rounded-xl border border-emerald-200 text-left text-xs text-slate-700 space-y-2">
                <div className="font-semibold text-emerald-900">
                  Account Activated ({registeredRole === 'HR_ADMIN' ? 'HR Administrator' : registeredRole})
                </div>
                <p>
                  {registeredRole === 'HR_ADMIN'
                    ? 'As the first registered user, you have been automatically promoted to the default HR Administrator with full system privileges and initialized leave balances.'
                    : 'Your account is active and your leave balances have been initialized.'}
                </p>
                <p>You may sign in immediately using <strong className="text-[#0d2836]">{formData.email}</strong>.</p>
              </div>
            ) : (
              <div className="p-4 bg-teal-50/50 rounded-xl border border-teal-200/80 text-left text-xs text-slate-700 space-y-2">
                <div className="font-semibold text-[#0d2836]">
                  Administrator Approval Required
                </div>
                <p>In accordance with internal company policy, your registration is pending review by an HR Administrator.</p>
                <p>Once verified, your leave balance quota will be allocated and you may sign in with your email address (<strong className="text-[#0d2836]">{formData.email}</strong>).</p>
              </div>
            )}

            <Link
              to="/login"
              className="inline-flex items-center justify-center w-full px-4 py-2.5 bg-[#0e4a5c] hover:bg-[#083543] text-white font-semibold rounded-lg shadow-xs transition"
            >
              {isActiveImmediately ? 'Proceed to Sign In →' : 'Return to Sign In →'}
            </Link>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-[#f2f8f8] flex flex-col justify-center py-12 sm:px-6 lg:px-8 relative">
      <div className="absolute top-4 right-4 sm:top-6 sm:right-6">
        <ThemeToggle />
      </div>
      <div className="sm:mx-auto sm:w-full sm:max-w-xl text-center">
        <Link to="/" className="inline-flex items-center gap-2 mb-3 group">
          <div className="w-10 h-10 rounded-xl bg-[#0e4a5c] text-white flex items-center justify-center font-bold text-base tracking-tight shadow-xs group-hover:bg-[#083543] transition">
            EM
          </div>
        </Link>
        <h1 className="text-2xl font-bold text-[#0d2836] tracking-tight">
          {isInitialSetup ? 'Initial System Setup' : 'Register employee account'}
        </h1>
        <p className="mt-1 text-xs text-slate-500">
          {isInitialSetup
            ? 'No users exist yet — the first registered account automatically becomes the default HR Administrator'
            : 'Enter your employee information and select your organization role'}
        </p>
      </div>

      <div className="mt-6 sm:mx-auto sm:w-full sm:max-w-xl">
        <div className="bg-white py-8 px-6 border border-teal-100 rounded-2xl sm:px-9 shadow-xs">
          {error && (
            <Alert
              type="error"
              message={error}
              onClose={() => setError(null)}
              className="mb-5"
            />
          )}

          <form onSubmit={handleSubmit} autoComplete="on" className="space-y-4">
            {/* Role Selection Grid or Initial HR Admin Bootstrap Notice */}
            {isInitialSetup ? (
              <div className="p-4 rounded-xl border border-teal-200 bg-teal-50/70 text-left flex items-start gap-3">
                <div className="w-9 h-9 rounded-lg bg-[#0e4a5c] text-white flex items-center justify-center shrink-0 mt-0.5">
                  <ShieldCheck className="w-5 h-5" />
                </div>
                <div className="space-y-1">
                  <div className="flex items-center gap-2 flex-wrap">
                    <span className="font-bold text-xs text-[#0d2836]">Default Role: HR Administrator</span>
                    <span className="px-2 py-0.5 text-xs font-bold uppercase tracking-wide rounded-full bg-emerald-100 text-emerald-800 border border-emerald-200">
                      Auto-Activated
                    </span>
                  </div>
                  <p className="text-xs text-slate-600 leading-relaxed">
                    As the first user registering on this system, your account will be automatically assigned the{' '}
                    <strong className="text-[#0d2836]">HR_ADMIN</strong> role with immediate access to manage employees,
                    approvals, leave policies, and help desk administration.
                  </p>
                </div>
              </div>
            ) : (
              <div>
                <label className="block text-xs font-semibold text-slate-900 mb-2">
                  Account Role <span className="text-rose-500">*</span>
                </label>
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                  {roleOptions.map((r) => {
                    const isSelected = formData.role === r.id;
                    return (
                      <div
                        key={r.id}
                        onClick={() => setFormData((prev) => ({ ...prev, role: r.id }))}
                        className={`p-3 rounded-xl border cursor-pointer transition text-left flex flex-col justify-between ${
                          isSelected
                            ? 'border-slate-950 bg-blue-50/70 ring-1 ring-slate-950 shadow-2xs'
                            : 'border-blue-200/80 bg-white hover:bg-blue-50/40'
                        }`}
                      >
                        <div className="flex items-center justify-between">
                          <span className="font-bold text-xs text-slate-950">{r.name}</span>
                          <span
                            className={`w-3.5 h-3.5 rounded-full border flex items-center justify-center ${
                              isSelected ? 'border-slate-950 bg-slate-950' : 'border-slate-300'
                            }`}
                          >
                            {isSelected && <span className="w-1 h-1 rounded-full bg-white" />}
                          </span>
                        </div>
                        <p className="text-xs text-slate-600 mt-1.5 leading-snug">{r.desc}</p>
                      </div>
                    );
                  })}
                </div>
              </div>
            )}

            {/* Name Fields */}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label className="block text-xs font-semibold text-slate-900 mb-1">
                  First Name <span className="text-rose-500">*</span>
                </label>
                <input
                  type="text"
                  required
                  name="firstName"
                  value={formData.firstName}
                  onChange={handleChange}
                  placeholder="e.g. Jane"
                  className="block w-full px-3.5 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 placeholder:text-slate-400 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                />
              </div>

              <div>
                <label className="block text-xs font-semibold text-slate-900 mb-1">
                  Last Name <span className="text-rose-500">*</span>
                </label>
                <input
                  type="text"
                  required
                  name="lastName"
                  value={formData.lastName}
                  onChange={handleChange}
                  placeholder="e.g. Doe"
                  className="block w-full px-3.5 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 placeholder:text-slate-400 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                />
              </div>
            </div>

            {/* Email */}
            <div>
              <label htmlFor="regEmail" className="block text-xs font-semibold text-slate-900 mb-1">
                Work Email <span className="text-rose-500">*</span>
              </label>
              <input
                id="regEmail"
                type="email"
                autoComplete="username"
                required
                name="email"
                value={formData.email}
                onChange={handleChange}
                placeholder="name@example.com"
                className="block w-full px-3.5 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 placeholder:text-slate-400 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
              />
            </div>

            {/* Password */}
            <div>
              <label htmlFor="regPassword" className="block text-xs font-semibold text-slate-900 mb-1">
                Password <span className="text-rose-500">*</span>
              </label>
              <div className="relative">
                <input
                  id="regPassword"
                  type={showPassword ? 'text' : 'password'}
                  autoComplete="new-password"
                  required
                  name="password"
                  minLength={8}
                  maxLength={72}
                  value={formData.password}
                  onChange={handleChange}
                  placeholder="8–72 characters"
                  className="block w-full px-3.5 pr-10 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 placeholder:text-slate-400 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                />
                <button
                  type="button"
                  onClick={() => setShowPassword(!showPassword)}
                  className="absolute inset-y-0 right-0 pr-3 flex items-center text-slate-400 hover:text-slate-600 focus:outline-hidden"
                  aria-label={showPassword ? 'Hide password' : 'Show password'}
                >
                  {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                </button>
              </div>
            </div>

            {/* Department and Job Title */}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label className="block text-xs font-semibold text-slate-900 mb-1">
                  Department
                </label>
                <select
                  name="departmentId"
                  value={formData.departmentId}
                  onChange={handleChange}
                  className="block w-full px-3 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                >
                  <option value="">Select Department...</option>
                  {departments.map((dept) => (
                    <option key={dept.id} value={dept.id}>
                      {dept.name} ({dept.code})
                    </option>
                  ))}
                </select>
              </div>

              <div>
                <label className="block text-xs font-semibold text-slate-900 mb-1">
                  Designation / Job Title
                </label>
                <input
                  type="text"
                  name="jobTitle"
                  value={formData.jobTitle}
                  onChange={handleChange}
                  placeholder={isInitialSetup ? 'e.g. HR Administrator' : 'e.g. Software Engineer'}
                  className="block w-full px-3.5 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 placeholder:text-slate-400 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                />
              </div>
            </div>

            {/* Phone & Profile Eligibility */}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label className="block text-xs font-semibold text-slate-900 mb-1">
                  Phone Number
                </label>
                <input
                  type="tel"
                  name="phone"
                  value={formData.phone}
                  onChange={handleChange}
                  placeholder="+254 700 000 000"
                  className="block w-full px-3.5 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 placeholder:text-slate-400 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                />
              </div>

              <div>
                <label htmlFor="regGender" className="block text-xs font-semibold text-slate-900 mb-1">
                  Leave Eligibility Profile
                </label>
                <select
                  id="regGender"
                  name="gender"
                  value={formData.gender}
                  onChange={handleChange}
                  className="block w-full px-3 py-2 border border-blue-200 rounded-lg text-sm text-slate-950 focus:outline-hidden focus:ring-1 focus:ring-slate-950 focus:border-slate-950 bg-white"
                >
                  <option value="">Prefer not to specify</option>
                  <option value="FEMALE">Female (Maternity eligibility)</option>
                  <option value="MALE">Male (Paternity eligibility)</option>
                  <option value="OTHER">Other</option>
                </select>
              </div>
            </div>

            <div className="flex items-center pt-1">
              <label className="flex items-center text-xs text-slate-600 cursor-pointer select-none">
                <input
                  type="checkbox"
                  id="registerRememberMe"
                  name="rememberMe"
                  checked={rememberMe}
                  onChange={(e) => setRememberMe(e.target.checked)}
                  className="h-4 w-4 rounded border-blue-200 text-slate-950 focus:ring-slate-950 cursor-pointer"
                />
                <span className="ml-2 font-medium">Keep me signed in on this browser</span>
              </label>
            </div>

            <div className="pt-2">
              <button
                type="submit"
                disabled={isSubmitting}
                className="w-full py-2.5 px-4 bg-[#0e4a5c] hover:bg-[#083543] focus:outline-hidden focus:ring-2 focus:ring-offset-1 focus:ring-[#0e4a5c] text-white rounded-lg text-sm font-semibold shadow-xs disabled:opacity-50 transition cursor-pointer"
              >
                {isSubmitting
                  ? 'Submitting registration...'
                  : isInitialSetup
                  ? 'Create HR Admin Account'
                  : 'Register Account'}
              </button>
            </div>
          </form>

          <div className="mt-6 text-center text-xs text-slate-500 border-t border-teal-100 pt-5">
            Already have an account?{' '}
            <Link to="/login" className="font-semibold text-[#0e4a5c] hover:underline transition">
              Sign in &rarr;
            </Link>
          </div>
        </div>
      </div>
    </div>
  );
};
