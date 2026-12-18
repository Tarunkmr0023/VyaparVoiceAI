import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { resolveSafeAuthRedirect, useAuth } from '../../app/AuthContext';
import { PasswordInput } from '../../components/PasswordInput';
import { ErrorBanner } from '../../components/StateBanner';
import { ThemeModeToggle } from '../../components/ThemeColorPicker';
import { useSupportedLanguages } from '../../hooks/useSupportedLanguages';
import { getErrorMessage } from '../../services/apiClient';

export function RegisterPage() {
  const { isAuthenticated, register } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const fromPath = resolveSafeAuthRedirect(location.state);
  const { languages, normalizeSupportedCode } = useSupportedLanguages();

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

    const selectedLanguage = normalizeSupportedCode(preferredLanguage);
    setSubmitting(true);
    try {
      await register({
        storeName: trimmedStore,
        ownerName: trimmedOwner,
        email: trimmedEmail,
        password,
        preferredLanguage: selectedLanguage,
      });
      navigate(fromPath, { replace: true });
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface flex flex-col px-4 py-3">
      <div className="w-full max-w-md mx-auto my-auto flex flex-col gap-3">
        <header className="relative flex flex-col items-center text-center gap-1">
          <div className="absolute right-0 top-0">
            <ThemeModeToggle variant="icon" />
          </div>
          <div className="flex items-center justify-center gap-2.5">
            <div className="w-10 h-10 shrink-0 rounded-lg bg-light-primary text-light-on-primary flex items-center justify-center shadow-sm">
              <span className="material-symbols-outlined text-[22px]" aria-hidden="true">
                graphic_eq
              </span>
            </div>
            <h1 className="font-headline text-headline-md text-light-on-surface">Create Store Account</h1>
          </div>
          <p className="font-body text-body-sm text-light-on-surface-variant">
            Launch your isolated digital ledger, billing, and multilingual voice assistant.
          </p>
        </header>

        {error ? <ErrorBanner message={error} /> : null}

        <form
          onSubmit={handleSubmit}
          noValidate
          className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-2.5"
        >
          <label className="flex flex-col gap-1">
            <span className="font-label text-label-md text-light-on-surface">Store name</span>
            <input
              type="text"
              name="storeName"
              value={storeName}
              onChange={(e) => setStoreName(e.target.value)}
              placeholder="e.g. Sharma Kirana & General Store"
              className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface"
            />
          </label>

          <label className="flex flex-col gap-1">
            <span className="font-label text-label-md text-light-on-surface">Owner name</span>
            <input
              type="text"
              name="ownerName"
              value={ownerName}
              onChange={(e) => setOwnerName(e.target.value)}
              placeholder="e.g. Rajesh Sharma"
              className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface"
            />
          </label>

          <label className="flex flex-col gap-1">
            <span className="font-label text-label-md text-light-on-surface">Store login email</span>
            <input
              type="email"
              name="email"
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="owner@yourstore.in"
              className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface"
            />
          </label>

          <PasswordInput
            label="Password (min 8 characters)"
            name="password"
            autoComplete="new-password"
            value={password}
            onChange={setPassword}
            placeholder="Create a strong password"
          />

          <label className="flex flex-col gap-1">
            <span className="font-label text-label-md text-light-on-surface">Preferred voice language</span>
            <select
              name="preferredLanguage"
              aria-label="Preferred language"
              value={normalizeSupportedCode(preferredLanguage)}
              onChange={(e) => setPreferredLanguage(e.target.value)}
              className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface"
            >
              {languages.map((lang) => (
                <option key={lang.code} value={lang.code}>
                  {lang.label}
                </option>
              ))}
            </select>
          </label>

          <button
            type="submit"
            disabled={submitting}
            className="w-full min-h-[44px] px-6 py-2.5 mt-1 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:opacity-60 font-label text-label-lg transition-colors duration-state-change"
          >
            {submitting ? 'Creating Store Account...' : 'Create Store Account'}
          </button>
        </form>

        <div className="text-center">
          <Link
            to="/login"
            state={location.state}
            className="font-label text-label-lg text-light-primary hover:underline inline-flex items-center gap-1 min-h-[36px] px-3"
          >
            Already registered? Sign in to your store
          </Link>
        </div>
      </div>
    </div>
  );
}
