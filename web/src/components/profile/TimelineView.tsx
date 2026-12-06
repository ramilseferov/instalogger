import React, { useMemo, useState } from 'react';
import { ChangeLog } from '../../types';
import { ArrowRight, Clock, Lock, Unlock, ExternalLink } from 'lucide-react';
import { useI18n, getLocaleTag } from '../../i18n';
import { EventIconBadge } from '../common/EventIconBadge';
import {
  resolveEventVisual,
  TONE_CLASSES,
  formatRelativeTime,
  normalizeEpochMs,
  EventCategory,
} from '../../utils/eventVisuals';

interface TimelineViewProps {
  logs: ChangeLog[];
}

type TimelineFilter = 'all' | EventCategory;

export const TimelineView: React.FC<TimelineViewProps> = ({ logs }) => {
  const { language, t } = useI18n();
  const locale = getLocaleTag(language);
  const [filter, setFilter] = useState<TimelineFilter>('all');

  const enriched = useMemo(
    () =>
      logs.map((log) => ({
        log,
        spec: resolveEventVisual(log.event_type, language, {
          oldValue: log.old_value,
          newValue: log.new_value,
        }),
        tsMs: normalizeEpochMs(log.timestamp),
      })),
    [logs, language]
  );

  const visible = useMemo(() => {
    if (filter === 'all') return enriched;
    return enriched.filter((e) => e.spec.category === filter);
  }, [enriched, filter]);

  if (logs.length === 0) {
    return (
      <div className="py-14 px-6 text-center bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] space-y-2.5">
        <div className="w-10 h-10 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] flex items-center justify-center mx-auto">
          <Clock size={18} strokeWidth={1.5} className="text-[var(--text-muted)]" />
        </div>
        <p className="text-sm font-medium text-[var(--text-primary)]">{t.timeline_empty_title}</p>
        <p className="text-xs text-[var(--text-muted)] max-w-sm mx-auto">{t.timeline_empty_desc}</p>
      </div>
    );
  }

  const renderCountDelta = (label: string, oldRaw: string, newRaw: string) => {
    const oldNum = parseInt(oldRaw, 10) || 0;
    const newNum = parseInt(newRaw, 10) || 0;
    const diff = newNum - oldNum;
    return (
      <div className="flex flex-wrap items-center gap-2 text-xs">
        <span className="font-medium text-[var(--text-primary)]">{label}</span>
        <span className="font-mono tabular-nums text-[var(--text-muted)]">
          {oldNum.toLocaleString()}
        </span>
        <ArrowRight size={12} strokeWidth={1.6} className="text-[var(--text-muted)]" />
        <span className="font-mono tabular-nums font-medium text-[var(--text-primary)]">
          {newNum.toLocaleString()}
        </span>
        <span
          className={`px-2 py-0.5 rounded-md text-[11px] font-mono font-medium tabular-nums ${
            diff > 0
              ? 'bg-emerald-500/12 text-emerald-700 dark:text-[#4cc38a]'
              : 'bg-rose-500/12 text-rose-600 dark:text-[#f87171]'
          }`}
        >
          {diff > 0 ? `+${diff.toLocaleString()}` : diff.toLocaleString()}
        </span>
      </div>
    );
  };

  const renderEventDetails = (log: ChangeLog) => {
    switch (log.event_type) {
      case 'privacy_change': {
        const isNowPublic = log.new_value === 'false';
        return (
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <span
              className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-md font-medium border ${
                isNowPublic
                  ? 'bg-emerald-500/12 text-emerald-700 dark:text-[#4cc38a] border-emerald-500/20'
                  : 'bg-amber-500/12 text-amber-700 dark:text-amber-300 border-amber-500/20'
              }`}
            >
              {isNowPublic ? <Unlock size={12} strokeWidth={1.6} /> : <Lock size={12} strokeWidth={1.6} />}
              {isNowPublic ? t.event_privacy_opened : t.event_privacy_closed}
            </span>
            <span className="text-[var(--text-secondary)]">
              {isNowPublic ? t.event_privacy_opened_desc : t.event_privacy_closed_desc}
            </span>
          </div>
        );
      }
      case 'username_change':
        return (
          <div className="space-y-1.5 text-xs">
            <div className="font-medium text-[var(--text-primary)]">{t.event_username_changed}</div>
            <div className="flex flex-wrap items-center gap-2 text-[var(--text-secondary)]">
              <span className="line-through bg-[var(--bg-subtle)] px-2 py-0.5 rounded-md font-mono">
                @{log.old_value}
              </span>
              <ArrowRight size={12} strokeWidth={1.6} className="text-[var(--text-muted)]" />
              <span className="font-medium text-[var(--accent)] bg-[var(--accent-soft)] px-2 py-0.5 rounded-md font-mono">
                @{log.new_value}
              </span>
            </div>
          </div>
        );
      case 'full_name_change':
        return (
          <div className="space-y-1 text-xs">
            <div className="font-medium text-[var(--text-primary)]">{t.event_fullname_changed}</div>
            <div className="flex flex-wrap items-center gap-2 text-[var(--text-secondary)]">
              <span className="line-through">{log.old_value || `(${t.empty_value})`}</span>
              <ArrowRight size={12} strokeWidth={1.6} className="text-[var(--text-muted)]" />
              <span className="font-medium text-[var(--text-primary)]">{log.new_value}</span>
            </div>
          </div>
        );
      case 'bio_change':
        return (
          <div className="space-y-1.5 text-xs">
            <div className="font-medium text-[var(--text-primary)]">{t.event_bio_changed}</div>
            <div className="p-3 rounded-xl bg-[var(--bg-subtle)] border border-[var(--border-subtle)] text-[var(--text-secondary)] whitespace-pre-line leading-relaxed">
              {log.new_value || `(${t.deleted_value})`}
            </div>
          </div>
        );
      case 'avatar_change': {
        const oldSrc = log.old_value.startsWith('/') ? log.old_value : `/${log.old_value}`;
        const newSrc = log.new_value.startsWith('/') ? log.new_value : `/${log.new_value}`;
        return (
          <div className="space-y-2 text-xs">
            <div className="font-medium text-[var(--text-primary)]">{t.event_avatar_changed}</div>
            <div className="flex items-center gap-3 bg-[var(--bg-subtle)] p-2.5 rounded-xl border border-[var(--border-subtle)] w-fit">
              <div className="w-11 h-11 rounded-full overflow-hidden border border-[var(--border-strong)] opacity-65">
                <img src={oldSrc} alt="" className="w-full h-full object-cover" />
              </div>
              <ArrowRight size={14} strokeWidth={1.6} className="text-[var(--text-muted)]" />
              <div className="w-11 h-11 rounded-full overflow-hidden border-2 border-[var(--accent)]">
                <img src={newSrc} alt="" className="w-full h-full object-cover" />
              </div>
            </div>
          </div>
        );
      }
      case 'post_count_change':
        return renderCountDelta(t.event_posts_changed, log.old_value, log.new_value);
      case 'followers_change':
        return renderCountDelta(t.event_followers_changed, log.old_value, log.new_value);
      case 'following_change':
        return renderCountDelta(t.event_following_changed, log.old_value, log.new_value);
      case 'post_vanished': {
        const [shortcode, relPath] = (log.old_value || '').split('|');
        const cleanPath = relPath
          ? (relPath.startsWith('/') ? relPath : `/${relPath}`).replace(/\.mp4$/i, '_thumb.jpg')
          : '';
        return (
          <div className="rounded-xl bg-rose-500/[0.07] border border-rose-500/20 p-3 flex items-start gap-3">
            {cleanPath && (
              <img
                src={cleanPath}
                alt={shortcode || ''}
                className="w-12 h-12 rounded-lg object-cover shrink-0 border border-rose-500/25 bg-[var(--bg-subtle)]"
                onError={(e) => {
                  (e.currentTarget as HTMLImageElement).style.display = 'none';
                }}
              />
            )}
            <div className="min-w-0 space-y-1 text-xs">
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-medium text-rose-600 dark:text-[#f87171]">
                  {t.event_post_vanished}
                </span>
                {shortcode && (
                  <span className="font-mono text-[11px] px-1.5 py-0.5 rounded bg-rose-500/12 text-rose-700 dark:text-rose-300">
                    /p/{shortcode}
                  </span>
                )}
              </div>
              {log.new_value && (
                <p className="text-[var(--text-secondary)] leading-relaxed break-words">
                  {log.new_value}
                </p>
              )}
            </div>
          </div>
        );
      }
      case 'post_added':
      case 'story_added':
      case 'story_vanished':
      case 'highlight_added':
      case 'highlight_vanished':
      case 'repost_added':
      case 'repost_vanished': {
        const isVanished = log.event_type.endsWith('vanished');
        const postAddedLabel =
          language === 'az'
            ? 'Yeni paylaşım'
            : language === 'ru'
            ? 'Новая публикация'
            : language === 'tr'
            ? 'Yeni gönderi'
            : 'New post';
        const label =
          log.event_type === 'post_added'
            ? postAddedLabel
            : log.event_type === 'story_added'
            ? t.event_story_added
            : log.event_type === 'story_vanished'
            ? t.event_story_vanished
            : log.event_type === 'highlight_added'
            ? t.event_highlight_added
            : log.event_type === 'highlight_vanished'
            ? t.event_highlight_vanished
            : log.event_type === 'repost_added'
            ? t.event_repost_added
            : t.event_repost_vanished;
        return (
          <div className="space-y-1 text-xs">
            <div className={`font-medium ${isVanished ? 'text-rose-600 dark:text-[#f87171]' : 'text-[var(--text-primary)]'}`}>
              {label}
            </div>
            {(log.new_value || log.old_value) && (
              <p className="text-[var(--text-secondary)] leading-relaxed">{log.new_value || log.old_value}</p>
            )}
          </div>
        );
      }
      case 'follower_gained':
      case 'follower_lost':
      case 'following_gained':
      case 'following_lost': {
        const isGain = log.event_type.endsWith('gained');
        const label =
          log.event_type === 'follower_gained'
            ? t.audit_new_followers
            : log.event_type === 'follower_lost'
            ? t.audit_unfollowers
            : log.event_type === 'following_gained'
            ? t.audit_new_following
            : t.audit_unfollowed;
        const userRef = (log.new_value || log.old_value || '').replace(/^@/, '');
        return (
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <span
              className={`px-2 py-0.5 rounded-md font-medium ${
                isGain
                  ? 'bg-emerald-500/12 text-emerald-700 dark:text-[#4cc38a]'
                  : 'bg-rose-500/12 text-rose-600 dark:text-[#f87171]'
              }`}
            >
              {label}
            </span>
            {userRef && (
              <a
                href={`https://www.instagram.com/${encodeURIComponent(userRef)}/`}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1 font-mono font-medium text-[var(--accent)] hover:underline"
              >
                @{userRef}
                <ExternalLink size={11} strokeWidth={1.6} />
              </a>
            )}
          </div>
        );
      }
      default:
        return (
          <div className="text-xs text-[var(--text-secondary)]">
            <span className="font-medium text-[var(--text-primary)]">{log.event_type}: </span>
            <span>{log.new_value}</span>
          </div>
        );
    }
  };

  const formatExact = (tsMs: number, fallback: string) => {
    if (!tsMs) return fallback;
    try {
      return new Date(tsMs).toLocaleString(locale, {
        day: '2-digit',
        month: '2-digit',
        year: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
      });
    } catch {
      return fallback;
    }
  };

  const filterChips: Array<{ id: TimelineFilter; label: string }> = [
    { id: 'all', label: t.all },
    {
      id: 'activity',
      label: language === 'az' ? 'Fəaliyyət' : language === 'ru' ? 'Активность' : language === 'tr' ? 'Etkinlik' : 'Activity',
    },
    {
      id: 'profile',
      label: language === 'az' ? 'Profil' : language === 'ru' ? 'Профиль' : language === 'tr' ? 'Profil' : 'Profile',
    },
    {
      id: 'privacy',
      label: language === 'az' ? 'Gizlilik' : language === 'ru' ? 'Приватность' : language === 'tr' ? 'Gizlilik' : 'Privacy',
    },
  ];

  return (
    <div className="space-y-4">
      <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
        {filterChips.map((chip) => {
          const active = filter === chip.id;
          const cnt = chip.id === 'all' ? enriched.length : enriched.filter((e) => e.spec.category === chip.id).length;
          return (
            <button
              key={chip.id}
              type="button"
              onClick={() => setFilter(chip.id)}
              className={`h-8 px-3 rounded-lg text-xs inline-flex items-center gap-1.5 border shrink-0 transition-colors duration-150 ${
                active
                  ? 'bg-[var(--bg-surface)] text-[var(--text-primary)] border-[var(--border-strong)] font-medium'
                  : 'bg-transparent text-[var(--text-secondary)] border-transparent hover:bg-[var(--bg-subtle)]/70'
              }`}
            >
              <span>{chip.label}</span>
              <span className="font-mono text-[11px] tabular-nums text-[var(--text-muted)]">{cnt}</span>
            </button>
          );
        })}
      </div>

      <div className="space-y-2.5">
        {visible.map(({ log, spec, tsMs }, idx) => {
          const tone = TONE_CLASSES[spec.tone];
          return (
            <div
              key={log.id}
              className={`cv-auto bg-[var(--bg-surface)] rounded-2xl border border-[var(--border-subtle)] overflow-hidden flex items-stretch animate-card-enter stagger-${Math.min((idx % 5) + 1, 5)}`}
            >
              <div className={`w-[3px] shrink-0 ${tone.bar} opacity-75`} />
              <div className="flex-1 min-w-0 p-4 flex items-start gap-3.5">
                <EventIconBadge spec={spec} highlighted size="sm" />
                <div className="flex-1 min-w-0 space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className={`inline-flex items-center px-2 py-0.5 rounded-md text-[11px] font-medium border ${tone.badge}`}>
                      {spec.badgeText}
                    </span>
                    <span
                      title={formatExact(tsMs, log.timestamp)}
                      className="font-mono text-[11px] tabular-nums text-[var(--text-muted)]"
                    >
                      {formatRelativeTime(tsMs || log.timestamp, language)} · {formatExact(tsMs, log.timestamp)}
                    </span>
                  </div>
                  {renderEventDetails(log)}
                </div>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
