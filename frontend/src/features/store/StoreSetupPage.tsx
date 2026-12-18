import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../../app/AuthContext';
import { useStore } from '../../app/StoreContext';
import { ErrorBanner, LoadingCard } from '../../components/StateBanner';
import { ThemeColorPicker } from '../../components/ThemeColorPicker';
import { FlowHeader } from '../../components/layout/FlowHeader';
import { useSupportedLanguages } from '../../hooks/useSupportedLanguages';
import { getErrorMessage } from '../../services/apiClient';
import { storeApi } from '../../services/vyaparApi';

export function StoreSetupPage() {
  const { logout } = useAuth();
  const { store, loading, error, refreshStore, setStore } = useStore();
  const { languages, normalizeSupportedCode } = useSupportedLanguages();
  const navigate = useNavigate();

  async function handleLogout() {
    await logout();
    navigate('/login', { replace: true });
  }

  const [name, setName] = useState('');
  const [ownerName, setOwnerName] = useState('');
  const [preferredLanguage, setPreferredLanguage] = useState('hinglish');
  const [poApprovalLimitInr, setPoApprovalLimitInr] = useState('10000');
  const [defaultCreditLimitInr, setDefaultCreditLimitInr] = useState('3500');
  const [poConfirmationPolicy, setPoConfirmationPolicy] = useState('CONFIRM_WITHIN_LIMIT');

  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);

  useEffect(() => {
    if (store) {
      setName(store.name);
      setOwnerName(store.ownerName);
      setPreferredLanguage(store.preferredLanguage);
      setPoApprovalLimitInr(String(store.poApprovalLimitInr));
      setDefaultCreditLimitInr(String(store.defaultCreditLimitInr));
      setPoConfirmationPolicy(store.poConfirmationPolicy);
    }
  }, [store]);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setSaveError(null);

    const parsedPoLimit = Number(poApprovalLimitInr);
    const parsedCreditLimit = Number(defaultCreditLimitInr);
    if (!name.trim() || !ownerName.trim()) {
      setSaveError('Store name and owner name are required.');
      return;
    }
    if (Number.isNaN(parsedPoLimit) || parsedPoLimit < 0 || Number.isNaN(parsedCreditLimit) || parsedCreditLimit < 0) {
      setSaveError('Approval and credit limits must be non-negative numbers.');
      return;
    }

    setSaving(true);
    try {
      const updated = await storeApi.updateCurrent({
        name: name.trim(),
        ownerName: ownerName.trim(),
        preferredLanguage: normalizeSupportedCode(preferredLanguage),
        poApprovalLimitInr: parsedPoLimit,
        defaultCreditLimitInr: parsedCreditLimit,
        poConfirmationPolicy,
      });
      setStore(updated);
      navigate('/', {
        replace: true,
        state: { storeSavedMessage: `Saved store configuration for ${updated.name}.` },
      });
    } catch (err) {
      setSaveError(getErrorMessage(err));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface">
      <div className="min-h-screen max-w-md md:max-w-2xl mx-auto flex flex-col justify-between">
        <FlowHeader title="Store Setup" backTo="/" backLabel="Back to Home Dashboard" />

        <main className="flex-1 px-4 py-3 flex flex-col gap-3">
          <header className="flex flex-col items-center text-center gap-1">
            <div className="flex items-center justify-center gap-2.5">
              <div className="w-10 h-10 shrink-0 rounded-lg bg-light-primary text-light-on-primary flex items-center justify-center shadow-sm">
                <span className="material-symbols-outlined text-[22px]" aria-hidden="true">
                  graphic_eq
                </span>
              </div>
              <h2 className="font-headline text-headline-md text-light-on-surface">VyaparVoice AI</h2>
            </div>
            <p className="font-body text-body-sm text-light-on-surface-variant">
              Apni dukaan ka hisaab, stock aur udhaar — configure your active store context.
            </p>
          </header>

          {loading ? <LoadingCard message="Loading active store configuration..." /> : null}
          {error ? <ErrorBanner message={error} onRetry={refreshStore} /> : null}

          {store ? (
            <form
              onSubmit={handleSubmit}
              className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-2.5"
            >
              <div className="rounded-md bg-light-surface-container-low border border-light-outline-variant px-3 py-2 flex items-center gap-2.5">
                <span className="material-symbols-outlined text-light-primary text-[20px] shrink-0" aria-hidden="true">
                  storefront
                </span>
                <div className="flex flex-col min-w-0">
                  <span className="font-label text-label-md text-light-on-surface">
                    Authenticated Store Session
                  </span>
                  <span className="font-body text-body-sm text-light-on-surface-variant truncate">
                    Signed in as{' '}
                    <strong className="text-light-on-surface">{store.loginEmail ?? store.ownerName}</strong> · Store ID{' '}
                    <code className="font-mono text-mono-sm text-light-on-surface">{store.id}</code>
                  </span>
                </div>
              </div>

              {saveError ? <ErrorBanner message={saveError} /> : null}

              <label className="flex flex-col gap-1">
                <span className="font-label text-label-md text-light-on-surface">Store name</span>
                <input
                  type="text"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  required
                  placeholder="e.g., Gupta Kirana"
                  className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface placeholder:text-light-outline focus:border-light-primary focus:ring-1 focus:ring-light-primary"
                />
              </label>

              <label className="flex flex-col gap-1">
                <span className="font-label text-label-md text-light-on-surface">Owner name</span>
                <input
                  type="text"
                  value={ownerName}
                  onChange={(e) => setOwnerName(e.target.value)}
                  required
                  placeholder="e.g., Rajesh Gupta"
                  className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface placeholder:text-light-outline focus:border-light-primary focus:ring-1 focus:ring-light-primary"
                />
              </label>

              <label className="flex flex-col gap-1">
                <span className="font-label text-label-md text-light-on-surface">Preferred voice language</span>
                <select
                  name="preferredLanguage"
                  aria-label="Preferred language"
                  value={normalizeSupportedCode(preferredLanguage)}
                  onChange={(e) => setPreferredLanguage(e.target.value)}
                  className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface focus:border-light-primary focus:ring-1 focus:ring-light-primary"
                >
                  {languages.map((lang) => (
                    <option key={lang.code} value={lang.code}>
                      {lang.label}
                    </option>
                  ))}
                </select>
              </label>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <label className="flex flex-col gap-1">
                  <span className="font-label text-label-md text-light-on-surface">PO approval limit (₹)</span>
                  <input
                    type="number"
                    min="0"
                    step="0.01"
                    value={poApprovalLimitInr}
                    onChange={(e) => setPoApprovalLimitInr(e.target.value)}
                    className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface tabular-nums"
                  />
                </label>

                <label className="flex flex-col gap-1">
                  <span className="font-label text-label-md text-light-on-surface">Default credit limit (₹)</span>
                  <input
                    type="number"
                    min="0"
                    step="0.01"
                    value={defaultCreditLimitInr}
                    onChange={(e) => setDefaultCreditLimitInr(e.target.value)}
                    className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface tabular-nums"
                  />
                </label>
              </div>

              <label className="flex flex-col gap-1">
                <span className="font-label text-label-md text-light-on-surface">PO confirmation policy</span>
                <select
                  value={poConfirmationPolicy}
                  onChange={(e) => setPoConfirmationPolicy(e.target.value)}
                  className="w-full min-h-[42px] px-3.5 py-2 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface"
                >
                  <option value="CONFIRM_WITHIN_LIMIT">Confirm automatically at or below PO limit</option>
                  <option value="REQUIRE_APPROVAL">Require owner approval for all POs</option>
                </select>
              </label>

              <ThemeColorPicker variant="inline" />

              <div className="flex flex-col sm:flex-row gap-2.5 pt-1">
                <button
                  type="submit"
                  disabled={saving}
                  className="flex-1 min-h-[44px] px-6 py-2.5 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:opacity-60 font-label text-label-lg transition-colors duration-state-change"
                >
                  {saving ? 'Saving Store Settings...' : 'Save Store Configuration'}
                </button>
                <Link
                  to="/"
                  className="min-h-[44px] px-5 py-2.5 rounded-full bg-light-surface-container-lowest text-light-primary border border-light-outline-variant hover:bg-light-surface-container-low inline-flex items-center justify-center font-label text-label-lg transition-colors duration-state-change"
                >
                  Open Store Dashboard
                </Link>
                <button
                  type="button"
                  onClick={() => void handleLogout()}
                  className="min-h-[44px] px-5 py-2.5 rounded-full bg-light-surface-container-lowest text-light-error border border-light-outline-variant hover:bg-light-surface-container-low font-label text-label-lg transition-colors duration-state-change"
                >
                  Logout
                </button>
              </div>
            </form>
          ) : null}
        </main>
      </div>
    </div>
  );
}
