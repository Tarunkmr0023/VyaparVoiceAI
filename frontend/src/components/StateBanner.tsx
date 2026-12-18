import { useEffect, useState, type ReactNode } from 'react';

export const BANNER_AUTO_HIDE_MS = 5000;

function useAutoDismiss(message: string, autoHideMs: number = BANNER_AUTO_HIDE_MS): boolean {
  const [visible, setVisible] = useState(true);

  useEffect(() => {
    setVisible(true);
    if (autoHideMs <= 0) {
      return undefined;
    }
    const timer = window.setTimeout(() => {
      setVisible(false);
    }, autoHideMs);
    return () => window.clearTimeout(timer);
  }, [message, autoHideMs]);

  return visible;
}

export function LoadingCard({ message = 'Loading live data from backend...' }: { message?: string }) {
  return (
    <div
      role="status"
      aria-live="polite"
      className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-5 flex items-center gap-3 text-light-on-surface-variant"
    >
      <span className="material-symbols-outlined animate-spin text-light-primary text-[22px]" aria-hidden="true">
        progress_activity
      </span>
      <span className="font-body text-body-md">{message}</span>
    </div>
  );
}

export function ErrorBanner({
  message,
  onRetry,
  autoHideMs = BANNER_AUTO_HIDE_MS,
}: {
  message: string;
  onRetry?: () => void;
  autoHideMs?: number;
}) {
  const visible = useAutoDismiss(message, autoHideMs);
  if (!visible) {
    return null;
  }

  return (
    <div
      role="alert"
      className="rounded-lg bg-light-error-container text-light-on-error-container border border-light-error/20 p-4 flex flex-col gap-3"
    >
      <div className="flex items-start gap-2.5">
        <span className="material-symbols-outlined text-[20px] shrink-0 mt-0.5" aria-hidden="true">
          error
        </span>
        <p className="font-body text-body-md text-pretty">{message}</p>
      </div>
      {onRetry ? (
        <div>
          <button
            type="button"
            onClick={onRetry}
            className="min-h-[40px] px-4 py-2 rounded-full bg-light-surface-container-lowest text-light-error border border-light-outline-variant font-label text-label-lg hover:bg-light-surface-container-low transition-colors duration-state-change"
          >
            Retry
          </button>
        </div>
      ) : null}
    </div>
  );
}

export function SuccessBanner({
  message,
  action,
  autoHideMs = BANNER_AUTO_HIDE_MS,
}: {
  message: string;
  action?: ReactNode;
  autoHideMs?: number;
}) {
  const visible = useAutoDismiss(message, autoHideMs);
  if (!visible) {
    return null;
  }

  return (
    <div
      role="status"
      aria-live="polite"
      className="rounded-lg bg-success-container text-on-success-container p-4 flex items-center justify-between gap-3"
    >
      <div className="flex items-center gap-2.5">
        <span className="material-symbols-outlined text-[22px] shrink-0" aria-hidden="true">
          check_circle
        </span>
        <p className="font-label text-label-lg text-pretty">{message}</p>
      </div>
      {action}
    </div>
  );
}

export function EmptyStateCard({
  icon = 'inbox',
  title,
  description,
  action,
}: {
  icon?: string;
  title: string;
  description: string;
  action?: ReactNode;
}) {
  return (
    <div className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-6 flex flex-col items-center text-center gap-3">
      <div className="w-12 h-12 rounded-full bg-light-surface-container-low text-light-on-surface-variant flex items-center justify-center">
        <span className="material-symbols-outlined text-[24px]" aria-hidden="true">
          {icon}
        </span>
      </div>
      <div className="flex flex-col gap-1">
        <h3 className="font-title text-title-md text-light-on-surface">{title}</h3>
        <p className="font-body text-body-md text-light-on-surface-variant max-w-sm">{description}</p>
      </div>
      {action}
    </div>
  );
}
