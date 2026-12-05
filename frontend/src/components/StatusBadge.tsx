import type { ReactNode } from 'react';

type BadgeTone = 'success' | 'warning' | 'error' | 'secondary' | 'neutral' | 'primary';

const TONE_CLASSES: Record<BadgeTone, string> = {
  success: 'bg-success-container text-on-success-container',
  warning: 'bg-warning-container text-on-warning-container',
  error: 'bg-light-error-container text-light-on-error-container',
  secondary: 'bg-light-secondary text-light-on-secondary',
  primary: 'bg-light-primary text-light-on-primary',
  neutral: 'bg-light-surface-container text-light-on-surface-variant border border-light-outline-variant',
};

export function StatusBadge({
  tone = 'neutral',
  icon,
  children,
  className = '',
}: {
  tone?: BadgeTone;
  icon?: string;
  children: ReactNode;
  className?: string;
}) {
  return (
    <span
      role="status"
      className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-full font-label text-label-sm whitespace-nowrap ${TONE_CLASSES[tone]} ${className}`}
    >
      {icon ? (
        <span className="material-symbols-outlined text-[14px]" aria-hidden="true">
          {icon}
        </span>
      ) : null}
      <span>{children}</span>
    </span>
  );
}
