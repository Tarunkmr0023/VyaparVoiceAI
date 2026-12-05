import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { resolveSafeAuthRedirect, useAuth } from '../../app/AuthContext';
import { ErrorBanner } from '../../components/StateBanner';
import { getErrorMessage } from '../../services/apiClient';

export function LoginPage() {
  const { isAuthenticated, login, sessionExpiredMessage, clearSessionExpiredMessage } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();

  const fromPath = resolveSafeAuthRedirect(location.state);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (isAuthenticated) {
    return <Navigate to={fromPath} replace />;
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    clearSessionExpiredMessage();

    const trimmedEmail = email.trim();
    if (!trimmedEmail || !trimmedEmail.includes('@')) {
      setError('Enter your registered store email address.');
      return;
    }
    if (!password) {
      setError('Enter your store account password.');
      return;
    }

    setSubmitting(true);
    try {
      await login({ email: trimmedEmail, password });
      navigate(fromPath, { replace: true });
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface flex flex-col justify-center px-4 py-8">
      <div className="w-full max-w-md mx-auto flex flex-col gap-6">
        <header className="flex flex-col items-center text-center gap-3">
          <div className="w-16 h-16 rounded-xl bg-light-primary text-light-on-primary flex items-center justify-center shadow-sm">
            <span className="material-symbols-outlined text-[32px]" aria-hidden="true">
              storefront
            </span>
          </div>
          <div className="flex flex-col gap-1">
            <h1 className="font-headline text-headline-lg-mobile text-light-on-surface">VyaparVoice AI</h1>
            <p className="font-body text-body-md text-light-on-surface-variant">
              Apni dukaan ka hisaab, stock aur udhaar — sign in to your store account.
            </p>
          </div>
        </header>

        {sessionExpiredMessage && !error ? <ErrorBanner message={sessionExpiredMessage} /> : null}
        {error ? <ErrorBanner message={error} /> : null}

        <form
          onSubmit={handleSubmit}
          noValidate
          className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-5 flex flex-col gap-4"
        >
          <div className="flex flex-col gap-1">
            <h2 className="font-title text-title-lg text-light-on-surface">Store Login</h2>
            <p className="font-body text-body-sm text-light-on-surface-variant">
              Access your billing, udhaar ledger, stock alerts, and voice assistant.
            </p>
          </div>

          <label className="flex flex-col gap-1.5">
            <span className="font-label text-label-lg text-light-on-surface">Store login email</span>
            <input
              type="email"
              name="email"
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="owner@yourstore.in"
              className="w-full min-h-[48px] px-4 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-lg text-light-on-surface"
            />
          </label>

          <label className="flex flex-col gap-1.5">
            <span className="font-label text-label-lg text-light-on-surface">Password</span>
            <input
              type="password"
              name="password"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Enter password"
              className="w-full min-h-[48px] px-4 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-lg text-light-on-surface"
            />
          </label>

          <button
            type="submit"
            disabled={submitting}
            className="w-full min-h-[48px] px-6 py-3 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:opacity-60 font-label text-label-lg transition-colors duration-state-change"
          >
            {submitting ? 'Signing In...' : 'Sign In to Store'}
          </button>
        </form>

        <div className="rounded-lg bg-light-surface-container-low border border-light-outline-variant p-4 text-center flex flex-col gap-2">
          <p className="font-body text-body-sm text-light-on-surface-variant">
            Setting up a new kirana store on VyaparVoice AI?
          </p>
          <Link
            to="/register"
            state={location.state}
            className="min-h-[44px] px-5 py-2.5 rounded-full bg-light-surface-container-lowest text-light-primary border border-light-outline-variant hover:bg-light-surface-container inline-flex items-center justify-center font-label text-label-lg transition-colors duration-state-change"
          >
            Register New Store Account
          </Link>
        </div>
      </div>
    </div>
  );
}
