import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { resolveSafeAuthRedirect, useAuth } from '../../app/AuthContext';
import { ErrorBanner } from '../../components/StateBanner';
import { getErrorMessage } from '../../services/apiClient';

const LANGUAGES = [
  { value: 'hi', label: 'हिंदी' },
  { value: 'hinglish', label: 'Hinglish' },
  { value: 'en', label: 'English' },
] as const;

export function RegisterPage() {
  const { isAuthenticated, register } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const fromPath = resolveSafeAuthRedirect(location.state);

  const [storeName, setStoreName] = useState('');
  const [ownerName, setOwnerName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [preferredLanguage, setPreferredLanguage] = useState('hinglish');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (isAuthenticated) {
    return <Navigate to={fromPath} replace />;
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);

    const trimmedStore = storeName.trim();
    const trimmedOwner = ownerName.trim();
    const trimmedEmail = email.trim();

    if (!trimmedStore || !trimmedOwner) {
      setError('Store name and owner name are required.');
      return;
    }
    if (!trimmedEmail || !trimmedEmail.includes('@')) {
      setError('Enter a valid login email address.');
      return;
    }
    if (password.length < 8) {
      setError('Password must be at least 8 characters long.');
      return;
    }

    setSubmitting(true);
    try {
      await register({
        storeName: trimmedStore,
        ownerName: trimmedOwner,
        email: trimmedEmail,
        password,
        preferredLanguage,
      });
      navigate(fromPath, { replace: true });
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface flex flex-col justify-center px-4 py-8">
      <div className="w-full max-w-md mx-auto flex flex-col gap-5">
        <header className="flex flex-col items-center text-center gap-3">
          <div className="w-16 h-16 rounded-xl bg-light-primary text-light-on-primary flex items-center justify-center shadow-sm">
            <span className="material-symbols-outlined text-[32px]" aria-hidden="true">
              graphic_eq
            </span>
          </div>
          <div className="flex flex-col gap-1">
            <h1 className="font-headline text-headline-lg-mobile text-light-on-surface">Create Store Account</h1>
            <p className="font-body text-body-md text-light-on-surface-variant">
              Launch your isolated digital ledger, billing, and multilingual voice assistant.
            </p>
          </div>
        </header>

        {error ? <ErrorBanner message={error} /> : null}

        <form
          onSubmit={handleSubmit}
          noValidate
          className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-5 flex flex-col gap-4"
        >
          <label className="flex flex-col gap-1.5">
            <span className="font-label text-label-lg text-light-on-surface">Store name</span>
            <input
              type="text"
              name="storeName"
              value={storeName}
              onChange={(e) => setStoreName(e.target.value)}
              placeholder="e.g. Sharma Kirana & General Store"
              className="w-full min-h-[48px] px-4 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-lg text-light-on-surface"
            />
          </label>

          <label className="flex flex-col gap-1.5">
            <span className="font-label text-label-lg text-light-on-surface">Owner name</span>
            <input
              type="text"
              name="ownerName"
              value={ownerName}
              onChange={(e) => setOwnerName(e.target.value)}
              placeholder="e.g. Rajesh Sharma"
              className="w-full min-h-[48px] px-4 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-lg text-light-on-surface"
            />
          </label>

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
            <span className="font-label text-label-lg text-light-on-surface">Password (min 8 characters)</span>
            <input
              type="password"
              name="password"
              autoComplete="new-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Create a strong password"
              className="w-full min-h-[48px] px-4 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-lg text-light-on-surface"
            />
          </label>

          <div className="flex flex-col gap-2">
            <span className="font-label text-label-lg text-light-on-surface">Preferred voice language</span>
            <div
              role="tablist"
              aria-label="Preferred language"
              className="grid grid-cols-3 p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1"
            >
              {LANGUAGES.map((lang) => {
                const selected = preferredLanguage === lang.value;
                return (
                  <button
                    key={lang.value}
                    type="button"
                    role="tab"
                    aria-selected={selected}
                    onClick={() => setPreferredLanguage(lang.value)}
                    className={`min-h-[44px] px-3 py-2 rounded-full font-label text-label-lg transition-colors duration-state-change ${
                      selected
                        ? 'bg-light-primary text-light-on-primary'
                        : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
                    }`}
                  >
                    {lang.label}
                  </button>
                );
              })}
            </div>
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="w-full min-h-[48px] px-6 py-3 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:opacity-60 font-label text-label-lg transition-colors duration-state-change"
          >
            {submitting ? 'Creating Store Account...' : 'Create Store Account'}
          </button>
        </form>

        <div className="text-center">
          <Link
            to="/login"
            state={location.state}
            className="font-label text-label-lg text-light-primary hover:underline inline-flex items-center gap-1 min-h-[44px] px-3"
          >
            Already registered? Sign in to your store
          </Link>
        </div>
      </div>
    </div>
  );
}
