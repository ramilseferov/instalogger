import React, { useState, useEffect } from 'react';
import { Target } from '../../types';
import { Card } from '../common/Card';
import { StatusBadge } from '../common/StatusBadge';
import { formatRelativeTime, normalizeEpochMs } from '../../utils/eventVisuals';
import { Zap, RefreshCw, ChevronRight, User, Pause, Play, Clock } from 'lucide-react';
import { useI18n } from '../../i18n';

interface TargetCardProps {
  target: Target;
  index?: number;
  checking?: boolean;
  onSelect: (target: Target) => void;
  onToggleTurbo: (target: Target, turbo: boolean) => void;
  onToggleStatus?: (target: Target, nextStatus: 'active' | 'paused') => void;
  onCheckNow: (target: Target) => void;
}

function formatInterval(target: Target): string {
  const sec = target.turbo_mode
    ? Math.min(Math.max(target.check_interval_seconds || 60, 30), 60)
    : Math.max(target.check_interval_seconds || 60, 30);
  if (sec >= 3600) return `${Math.round(sec / 3600)}h`;
  if (sec >= 60) return `${Math.round(sec / 60)}m`;
  return `${sec}s`;
}

export const TargetCard: React.FC<TargetCardProps> = ({
  target,
  index = 0,
  checking = false,
  onSelect,
  onToggleTurbo,
  onToggleStatus,
  onCheckNow,
}) => {
  const { t, language } = useI18n();
  const [avatarFailed, setAvatarFailed] = useState(false);
  useEffect(() => {
    setAvatarFailed(false);
  }, [target.id, target.profile_pic_path]);
  const isPaused = target.status === 'paused';
  const latestStoryMs = normalizeEpochMs(target.latest_story_at);
  const hasActiveStory = latestStoryMs > 0 && Date.now() - latestStoryMs < 24 * 60 * 60 * 1000;

  return (
    <Card
      index={index}
      onClick={() => onSelect(target)}
      className="group relative flex flex-col gap-4"
    >
      {/* Top Identity Row */}
      <div className="flex items-start justify-between gap-3">
        <div className="flex items-center gap-3.5 min-w-0">
          <div
            className={`shrink-0 rounded-full p-[2px] ${
              hasActiveStory
                ? 'bg-gradient-to-tr from-amber-500 via-pink-500 to-violet-500'
                : 'bg-[var(--border-strong)]'
            }`}
          >
            <div className="w-12 h-12 rounded-full bg-[var(--bg-subtle)] flex items-center justify-center text-[var(--text-muted)] overflow-hidden border-2 border-[var(--bg-surface)]">
              {target.profile_pic_path && !avatarFailed ? (
                <img
                  src={
                    target.profile_pic_path.startsWith('/')
                      ? target.profile_pic_path
                      : `/${target.profile_pic_path}`
                  }
                  alt={target.username}
                  onError={() => setAvatarFailed(true)}
                  className="w-full h-full object-cover"
                />
              ) : (
                <User size={18} strokeWidth={1.6} />
              )}
            </div>
          </div>

          <div className="min-w-0">
            <div className="flex items-center gap-1.5 flex-wrap">
              <h3 className="font-medium text-[15px] text-[var(--text-primary)] group-hover:text-[var(--accent)] transition-colors duration-150 truncate">
                @{target.username}
              </h3>
              {hasActiveStory && (
                <span className="text-[11px] font-medium px-2 py-0.5 rounded-md bg-pink-500/12 text-pink-600 dark:text-pink-400 border border-pink-500/25">
                  {t.story_badge}
                </span>
              )}
            </div>
            <p className="text-xs text-[var(--text-muted)] truncate mt-0.5">
              {target.full_name || t.no_name}
            </p>
            <div className="mt-2 flex items-center gap-1.5 flex-wrap">
              <StatusBadge status={target.is_private ? 'private' : 'public'} />
              {isPaused ? (
                <StatusBadge status="inactive" />
              ) : (
                <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-xs font-mono tabular-nums bg-[var(--bg-subtle)] text-[var(--text-secondary)] border border-[var(--border-subtle)]">
                  <Clock size={11} strokeWidth={1.6} className="text-[var(--text-muted)]" />
                  {formatInterval(target)}
                </span>
              )}
              {target.turbo_mode && <StatusBadge status="turbo" />}
            </div>
          </div>
        </div>

        <ChevronRight
          size={16}
          strokeWidth={1.6}
          className="text-[var(--text-muted)] group-hover:text-[var(--text-primary)] group-hover:translate-x-0.5 transition-[color,transform] duration-150 shrink-0 mt-1"
        />
      </div>

      {/* Aligned 3-Column Tabular Metrics */}
      <div className="grid grid-cols-3 gap-2 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] p-2.5">
        <div className="px-1.5">
          <div className="text-[11px] text-[var(--text-muted)] truncate">{t.followers}</div>
          <div className="mt-0.5 text-sm font-medium text-[var(--text-primary)] tabular-nums font-mono">
            {(target.followers_count || 0).toLocaleString()}
          </div>
        </div>
        <div className="px-1.5 border-l border-[var(--border-subtle)]">
          <div className="text-[11px] text-[var(--text-muted)] truncate">{t.following}</div>
          <div className="mt-0.5 text-sm font-medium text-[var(--text-primary)] tabular-nums font-mono">
            {(target.following_count || 0).toLocaleString()}
          </div>
        </div>
        <div className="px-1.5 border-l border-[var(--border-subtle)]">
          <div className="text-[11px] text-[var(--text-muted)] truncate">{t.instagram_posts}</div>
          <div className="mt-0.5 text-sm font-medium text-[var(--text-primary)] tabular-nums font-mono">
            {(target.media_count || 0).toLocaleString()}
          </div>
        </div>
      </div>

      {/* Footer Meta + Quiet Quick Controls */}
      <div className="flex items-center justify-between gap-2 pt-3 border-t border-[var(--border-subtle)]">
        <span className="text-[11px] font-mono tabular-nums text-[var(--text-muted)] truncate">
          {target.last_checked_at
            ? formatRelativeTime(target.last_checked_at, language)
            : language === 'az'
            ? 'Gözləyir'
            : 'Pending'}
        </span>

        <div className="flex items-center gap-1 shrink-0" onClick={(e) => e.stopPropagation()}>
          {onToggleStatus && (
            <button
              type="button"
              onClick={() => onToggleStatus(target, isPaused ? 'active' : 'paused')}
              title={isPaused ? t.status_active : t.status_paused}
              aria-label={isPaused ? t.status_active : t.status_paused}
              className={`w-8 h-8 rounded-lg border flex items-center justify-center transition-colors duration-150 ${
                isPaused
                  ? 'bg-amber-500/12 border-amber-500/25 text-amber-600 dark:text-amber-400'
                  : 'border-transparent text-[var(--text-muted)] hover:bg-[var(--bg-subtle)] hover:text-[var(--text-primary)]'
              }`}
            >
              {isPaused ? <Play size={14} strokeWidth={1.6} /> : <Pause size={14} strokeWidth={1.6} />}
            </button>
          )}
          <button
            type="button"
            onClick={() => onToggleTurbo(target, !target.turbo_mode)}
            title={t.turbo_mode}
            aria-label={t.turbo_mode}
            className={`w-8 h-8 rounded-lg border flex items-center justify-center transition-colors duration-150 ${
              target.turbo_mode
                ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                : 'border-transparent text-[var(--text-muted)] hover:bg-[var(--bg-subtle)] hover:text-[var(--text-primary)]'
            }`}
          >
            <Zap size={14} strokeWidth={1.6} />
          </button>
          <button
            type="button"
            onClick={() => onCheckNow(target)}
            disabled={checking}
            title={t.check_now}
            aria-label={t.check_now}
            className="w-8 h-8 rounded-lg border border-transparent flex items-center justify-center text-[var(--text-muted)] hover:bg-[var(--bg-subtle)] hover:text-[var(--accent)] disabled:opacity-45 transition-colors duration-150"
          >
            <RefreshCw
              size={14}
              strokeWidth={1.6}
              className={checking ? 'animate-spin text-[var(--accent)]' : ''}
            />
          </button>
        </div>
      </div>
    </Card>
  );
};
