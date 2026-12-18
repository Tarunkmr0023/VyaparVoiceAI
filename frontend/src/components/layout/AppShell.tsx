import type { ReactNode } from 'react';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { useAuth } from '../../app/AuthContext';
import { useStore } from '../../app/StoreContext';
import { ThemeColorPicker, ThemeModeToggle } from '../ThemeColorPicker';
import { languageDisplayLabel } from '../../utils/format';

interface NavItem {
  to: string;
  label: string;
  icon: string;
  end?: boolean;
}

const DESKTOP_NAV_ITEMS: NavItem[] = [
  { to: '/', label: 'Home', icon: 'home', end: true },
  { to: '/sales', label: 'Sales', icon: 'receipt_long' },
  { to: '/inventory', label: 'Inventory', icon: 'inventory_2' },
  { to: '/udhaar', label: 'Udhaar', icon: 'menu_book' },
  { to: '/purchase-orders', label: 'Purchase Orders', icon: 'local_shipping' },
  { to: '/approvals', label: 'Approvals', icon: 'verified_user' },
  { to: '/activity', label: 'Activity & AI Cost', icon: 'insights' },
  { to: '/voice', label: 'Voice Assistant', icon: 'mic' },
];

export function AppShell({
  subtitle,
  showBottomNav = true,
  customHeader,
  children,
}: {
  subtitle?: string;
  showBottomNav?: boolean;
  customHeader?: ReactNode;
  children: ReactNode;
}) {
  const { logout } = useAuth();
  const { store, pendingApprovalsCount } = useStore();
  const navigate = useNavigate();

  async function handleLogout() {
    await logout();
    navigate('/login', { replace: true });
  }

  const storeName = store?.name ?? 'VyaparVoice Store';
  const greeting = subtitle ?? (store ? `Namaste, ${store.ownerName}` : 'Loading store...');
  const langLabel = languageDisplayLabel(store?.preferredLanguage);

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface">
      <div className="md:max-w-6xl md:mx-auto md:grid md:grid-cols-[240px_1fr] md:gap-6 md:px-6">
        {/* Desktop Navigation Rail (keeps mobile-first identity while adapting cleanly to md+) */}
        <aside
          aria-label="Desktop navigation"
          className="hidden md:flex md:flex-col md:sticky md:top-0 md:h-screen md:py-5 md:gap-4"
        >
          <Link
            to="/setup"
            className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex items-center gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
          >
            <div className="w-10 h-10 rounded-full bg-light-primary text-light-on-primary flex items-center justify-center shrink-0">
              <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                storefront
              </span>
            </div>
            <div className="min-w-0">
              <p className="font-title text-title-md text-light-on-surface truncate">{storeName}</p>
              <p className="font-label text-label-sm text-light-on-surface-variant truncate">{greeting}</p>
            </div>
          </Link>

          <nav className="flex-1 rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-2 flex flex-col gap-1">
            {DESKTOP_NAV_ITEMS.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                className={({ isActive }) =>
                  `min-h-[48px] px-3.5 py-2.5 rounded-md flex items-center justify-between gap-2 font-label text-label-lg transition-colors duration-state-change ${
                    isActive
                      ? 'bg-light-primary text-light-on-primary'
                      : 'text-light-on-surface-variant hover:bg-light-surface-container-low hover:text-light-on-surface'
                  }`
                }
              >
                {({ isActive }) => (
                  <>
                    <span className="flex items-center gap-2.5 min-w-0">
                      <span
                        className={`material-symbols-outlined text-[20px] ${isActive ? 'material-symbols-filled' : ''}`}
                        aria-hidden="true"
                      >
                        {item.icon}
                      </span>
                      <span className="truncate">{item.label}</span>
                    </span>
                    {item.to === '/approvals' && pendingApprovalsCount > 0 ? (
                      <span className="min-w-[22px] h-5 px-1.5 rounded-full bg-light-secondary text-light-on-secondary font-label text-label-sm tabular-nums inline-flex items-center justify-center">
                        {pendingApprovalsCount}
                      </span>
                    ) : null}
                  </>
                )}
              </NavLink>
            ))}
          </nav>

          <ThemeModeToggle variant="sidebar" />
          <ThemeColorPicker variant="sidebar" />
          <Link
            to="/setup"
            className="min-h-[48px] px-4 py-2.5 rounded-lg bg-light-surface-container-lowest border border-light-outline-variant flex items-center justify-between gap-2 font-label text-label-lg text-light-on-surface-variant hover:bg-light-surface-container-low transition-colors duration-state-change"
          >
            <span className="flex items-center gap-2">
              <span className="w-2 h-2 rounded-full bg-success" aria-hidden="true" />
              <span>Store Setup ({langLabel})</span>
            </span>
            <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
              settings
            </span>
          </Link>

          <button
            type="button"
            onClick={() => void handleLogout()}
            className="min-h-[44px] px-4 py-2 rounded-lg bg-light-surface-container-lowest border border-light-outline-variant flex items-center justify-between gap-2 font-label text-label-lg text-light-on-surface-variant hover:bg-light-surface-container-low hover:text-light-error transition-colors duration-state-change"
          >
            <span>Logout</span>
            <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
              logout
            </span>
          </button>
        </aside>

        {/* Main Content Canvas (max-w-md on mobile, natural fluid width on md+) */}
        <div
          className={`min-h-screen max-w-md mx-auto md:max-w-none md:mx-0 flex flex-col bg-light-surface ${
            showBottomNav ? 'pb-24 md:pb-8' : 'pb-6'
          }`}
        >
          {customHeader ?? (
            <header className="sticky top-0 z-30 bg-light-surface-container-lowest border-b border-light-outline-variant px-4 py-3 flex items-center justify-between gap-3 md:rounded-b-lg md:border-x">
              <div className="flex items-center gap-2.5 min-w-0">
                <div className="w-9 h-9 rounded-full bg-light-primary text-light-on-primary flex items-center justify-center shrink-0">
                  <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                    storefront
                  </span>
                </div>
                <div className="flex flex-col min-w-0">
                  <span className="font-title text-title-md text-light-on-surface truncate">{storeName}</span>
                  <span className="font-label text-label-sm text-light-on-surface-variant truncate">{greeting}</span>
                </div>
              </div>

              <div className="flex items-center gap-2 shrink-0">
                <ThemeModeToggle variant="icon" />
                <ThemeColorPicker variant="popover" />
                <Link
                  to="/setup"
                  className="inline-flex items-center gap-1.5 min-h-[36px] px-2.5 py-1 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface-variant hover:bg-light-surface-container transition-colors duration-state-change"
                >
                  <span className="w-2 h-2 rounded-full bg-success" aria-hidden="true" />
                  <span className="font-label text-label-sm">{langLabel}</span>
                </Link>
                <Link
                  to="/approvals"
                  aria-label={`Approval Center, ${pendingApprovalsCount} pending`}
                  className="relative inline-flex items-center justify-center w-11 h-11 rounded-full bg-light-surface-container-low text-light-on-surface hover:bg-light-surface-container transition-colors duration-state-change"
                >
                  <span className="material-symbols-outlined text-[22px]" aria-hidden="true">
                    notifications
                  </span>
                  {pendingApprovalsCount > 0 ? (
                    <span
                      aria-hidden="true"
                      className="absolute -top-0.5 -right-0.5 min-w-5 h-5 px-1 rounded-full bg-light-secondary text-light-on-secondary flex items-center justify-center font-label text-label-sm tabular-nums"
                    >
                      {pendingApprovalsCount}
                    </span>
                  ) : null}
                </Link>
                <button
                  type="button"
                  onClick={() => void handleLogout()}
                  aria-label="Logout"
                  title="Logout"
                  className="md:hidden inline-flex items-center justify-center w-10 h-10 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface-variant hover:bg-light-surface-container hover:text-light-error transition-colors duration-state-change"
                >
                  <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                    logout
                  </span>
                </button>
              </div>
            </header>
          )}

          <main className="flex-1 flex flex-col">{children}</main>

          {/* Mobile Bottom Navigation Bar */}
          {showBottomNav ? (
            <nav
              aria-label="Main navigation"
              className="md:hidden fixed bottom-0 left-0 right-0 max-w-md mx-auto z-30 bg-light-surface-container-lowest border-t border-light-outline-variant px-2 py-2 grid grid-cols-5 items-center"
            >
              <NavLink
                to="/"
                end
                className={({ isActive }) =>
                  `flex flex-col items-center justify-center gap-0.5 py-1 ${
                    isActive ? 'text-light-primary' : 'text-light-on-surface-variant hover:text-light-primary'
                  }`
                }
              >
                {({ isActive }) => (
                  <>
                    <span
                      className={`material-symbols-outlined text-[22px] ${isActive ? 'material-symbols-filled' : ''}`}
                      aria-hidden="true"
                    >
                      home
                    </span>
                    <span className="font-label text-label-sm">Home</span>
                  </>
                )}
              </NavLink>

              <NavLink
                to="/sales"
                className={({ isActive }) =>
                  `flex flex-col items-center justify-center gap-0.5 py-1 ${
                    isActive ? 'text-light-primary' : 'text-light-on-surface-variant hover:text-light-primary'
                  }`
                }
              >
                {({ isActive }) => (
                  <>
                    <span
                      className={`material-symbols-outlined text-[22px] ${isActive ? 'material-symbols-filled' : ''}`}
                      aria-hidden="true"
                    >
                      receipt_long
                    </span>
                    <span className="font-label text-label-sm">Sales</span>
                  </>
                )}
              </NavLink>

              <div className="flex justify-center -mt-6">
                <Link
                  to="/voice"
                  aria-label="Open Voice Assistant"
                  className="w-14 h-14 rounded-full bg-light-primary text-light-on-primary shadow-md flex items-center justify-center hover:bg-light-primary-container transition-colors duration-state-change"
                >
                  <span className="material-symbols-outlined material-symbols-filled text-[28px]" aria-hidden="true">
                    mic
                  </span>
                </Link>
              </div>

              <NavLink
                to="/udhaar"
                className={({ isActive }) =>
                  `flex flex-col items-center justify-center gap-0.5 py-1 ${
                    isActive ? 'text-light-primary' : 'text-light-on-surface-variant hover:text-light-primary'
                  }`
                }
              >
                {({ isActive }) => (
                  <>
                    <span
                      className={`material-symbols-outlined text-[22px] ${isActive ? 'material-symbols-filled' : ''}`}
                      aria-hidden="true"
                    >
                      menu_book
                    </span>
                    <span className="font-label text-label-sm">Udhaar</span>
                  </>
                )}
              </NavLink>

              <NavLink
                to="/inventory"
                className={({ isActive }) =>
                  `flex flex-col items-center justify-center gap-0.5 py-1 ${
                    isActive ? 'text-light-primary' : 'text-light-on-surface-variant hover:text-light-primary'
                  }`
                }
              >
                {({ isActive }) => (
                  <>
                    <span
                      className={`material-symbols-outlined text-[22px] ${isActive ? 'material-symbols-filled' : ''}`}
                      aria-hidden="true"
                    >
                      inventory_2
                    </span>
                    <span className="font-label text-label-sm">Stock</span>
                  </>
                )}
              </NavLink>
            </nav>
          ) : null}
        </div>
      </div>
    </div>
  );
}
