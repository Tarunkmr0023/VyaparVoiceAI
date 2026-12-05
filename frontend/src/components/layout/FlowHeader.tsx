import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';

export function FlowHeader({
  title,
  backTo = '/',
  backLabel = 'Back',
  rightSlot,
}: {
  title: string;
  backTo?: string;
  backLabel?: string;
  rightSlot?: ReactNode;
}) {
  return (
    <header className="sticky top-0 z-30 bg-light-surface-container-lowest border-b border-light-outline-variant px-4 py-3 flex items-center justify-between gap-3">
      <Link
        to={backTo}
        aria-label={backLabel}
        className="w-11 h-11 rounded-full bg-light-surface-container-low text-light-on-surface flex items-center justify-center hover:bg-light-surface-container transition-colors duration-state-change shrink-0"
      >
        <span className="material-symbols-outlined text-[22px]" aria-hidden="true">
          arrow_back
        </span>
      </Link>
      <h1 className="font-headline text-headline-md text-light-on-surface truncate">{title}</h1>
      <div className="min-w-[44px] flex items-center justify-end">{rightSlot}</div>
    </header>
  );
}
