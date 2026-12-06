import React from 'react';
import { Lock, Globe, Zap, PauseCircle } from 'lucide-react';
import { useI18n } from '../../i18n';

interface StatusBadgeProps {
  status: 'public' | 'private' | 'turbo' | 'inactive';
  className?: string;
}

export const StatusBadge: React.FC<StatusBadgeProps> = ({ status, className = '' }) => {
  const { t } = useI18n();

  if (status === 'public') {
    return (
      <span
        className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-medium bg-emerald-500/12 text-emerald-700 dark:text-[#4cc38a] border border-emerald-500/20 ${className}`}
      >
        <Globe size={12} strokeWidth={1.6} />
        {t.public}
      </span>
    );
  }

  if (status === 'private') {
    return (
      <span
        className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-medium bg-amber-500/12 text-amber-700 dark:text-amber-300 border border-amber-500/20 ${className}`}
      >
        <Lock size={12} strokeWidth={1.6} />
        {t.private}
      </span>
    );
  }

  if (status === 'turbo') {
    return (
      <span
        className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-medium bg-[var(--accent-soft)] text-[var(--accent)] border border-[var(--accent)]/25 ${className}`}
      >
        <Zap size={12} strokeWidth={1.6} />
        {t.turbo_active}
      </span>
    );
  }

  return (
    <span
      className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-medium bg-[var(--bg-subtle)] text-[var(--text-muted)] border border-[var(--border-subtle)] ${className}`}
    >
      <PauseCircle size={12} strokeWidth={1.6} />
      {t.status_paused}
    </span>
  );
};
